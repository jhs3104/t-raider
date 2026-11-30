package com.traid.agent.command.application

import com.traid.account.query.AccountQuery
import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.service.CanonicalJson
import com.traid.agent.command.domain.vo.AgentKind
import com.traid.agent.command.domain.vo.AgentPrompt
import com.traid.agent.command.domain.vo.AgentPrompts
import com.traid.agent.command.domain.vo.DeliberatedOpinion
import com.traid.agent.command.domain.vo.DeliberationContext
import com.traid.agent.command.domain.vo.FinalInput
import com.traid.agent.command.domain.vo.InputKind
import com.traid.agent.command.domain.vo.OpinionReview
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.ReviewInput
import com.traid.agent.command.domain.vo.TradeOpinion
import com.traid.common.Symbol
import com.traid.common.sha256Hex
import com.traid.news.query.EventClusterQuery
import com.traid.trading.query.TradingQuery
import org.slf4j.LoggerFactory
import java.time.Clock
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class DeliberationReport(
    val waiting: Int,
    val started: Int,
    val completed: Int,
    val closed: Int,
    val skippedDisabled: Boolean = false,
)

/**
 * 협의 (ADR-0022) 1단계 "그림자". 엔진은 계속 한 번짜리 의견(`opinion-v2`)을 쓰고, 같은 부른 묶음에 대해 협의를 따로 만들고 저장하고 채점한다.
 *
 * 협의를 부르는 것은 한 번짜리 의견이다: 최근 [lateAfter][AgentSettings.trigger] 안에 저장된 `opinion-v2` 의견 가운데 같은 부른 묶음에
 * `opinion-v3` 최종이 아직 없는 것. 그래서 협의는 묶음을 소비하지 않고(쉬는 시간과 대기열은 한 번짜리 의견의 것 그대로다) 같은 묶음 짝으로
 * v2와 v3를 나란히 잴 수 있다. 입력 스냅샷은 같은 코드([OpinionSnapshotBuilder])로 협의를 여는 시각에 다시 만든다.
 *
 * 단계: 초안(`opinion-v3`) → 검토(`review-v1`) → 되묻기(코드, 많아야 하나) → 최종(`opinion-v3`). 검토가 반박도 요청도 없으면 최종은 초안을 옮긴다.
 * 단계마다 메시지 하나를 한 트랜잭션으로 넣는다. 검토나 최종이 실패하면 협의는 닫히고 최종을 만들지 않는다(초안만 남고 엔진은 쓰지 않는다).
 * 다시 하는 횟수는 묶음마다 `max-attempts`이고, 버린 출력(`opinion-v3`, `review-v1`)의 수로 센다. 모든 단계는 그 의견의 등급(보유 P1, 나머지 P3)이다.
 * 협의는 한 번에 끝까지 진행하고 다른 협의가 끼어들지 않는다(훑기 하나가 차례로 돈다). 근거(reasons)는 어떤 프롬프트에도 넣지 않는다.
 */
class DeliberationService(
    private val llm: AgentLlm,
    private val snapshots: OpinionSnapshotBuilder,
    private val followUps: DeliberationFollowUps,
    private val clusters: EventClusterQuery,
    private val account: AccountQuery,
    private val trading: TradingQuery,
    private val messages: AgentMessageRepository,
    private val rejections: AgentRejectionRepository,
    private val settings: AgentSettings,
    private val clock: Clock,
    private val status: AgentStatusBoard = AgentStatusBoard(),
) {
    private val log = LoggerFactory.getLogger(DeliberationService::class.java)
    private val caller = AgentCaller(llm, rejections, clock)
    private val opinionPrompt = AgentPrompts.OPINION_V3
    private val reviewPrompt = AgentPrompts.REVIEW
    private val running = AtomicBoolean(false)

    fun scan(): DeliberationReport {
        if (!running.compareAndSet(false, true)) return DeliberationReport(0, 0, 0, 0)
        try {
            return scanOnce()
        } finally {
            running.set(false)
        }
    }

    private fun scanOnce(): DeliberationReport {
        val now = clock.instant()
        if (!settings.deliberationEnabled || !llm.enabled) {
            status.record(AgentStatusBoard.DeliberationScan(now, false, 0, 0, 0, 0, 0, null))
            return DeliberationReport(0, 0, 0, 0, skippedDisabled = true)
        }
        val waiting =
            try {
                messages.awaitingDeliberation(now.minus(settings.trigger.lateAfter), TradeOpinion.PROMPT_VERSION, opinionPrompt.version)
            } catch (e: Exception) {
                log.warn("deliberation scan could not read its queue: {}", e.javaClass.simpleName)
                status.record(AgentStatusBoard.DeliberationScan(now, true, 0, 0, 0, 0, 0, e.javaClass.simpleName))
                return DeliberationReport(0, 0, 0, 0)
            }
        val refs = waiting.mapNotNull { it.triggerClusterId?.toString() }
        val tried = if (refs.isEmpty()) emptyMap() else rejections.attemptsFor(setOf(opinionPrompt.version, reviewPrompt.version), refs)
        val eligible = waiting.filter { (tried[it.triggerClusterId.toString()] ?: 0) < settings.trigger.maxAttempts }
        val held = heldSymbols()
        // 보유 종목(P1)이 먼저, 그다음 오래 기다린 순서.
        val jobs =
            eligible
                .sortedWith(compareBy<AgentMessage>({ !held.contains(it.market to it.symbol) }, { it.createdAt }, { it.id }))
                .take(settings.deliberationMaxPerCycle)
        val facts = if (jobs.isEmpty()) null else snapshots.facts(now, runCatching { trading.positions() }.getOrDefault(emptyList()))
        var completed = 0
        var closed = 0
        for (source in jobs) {
            // 그림자 단계(ADR-0022 8절 1단계)에서는 협의가 엔진에 쓰이지 않으므로 보유 종목이어도 가장 낮은 의견 등급으로 부른다.
            // 엔진이 쓰는 한 번짜리 의견(P1)과 공시 판정(P2)을 앞지르지 않게 한다. 2단계에서 보유 등급을 다시 준다.
            val work = AgentWork.OPINION_OTHER
            val done =
                try {
                    deliberate(source, work, facts!!)
                } catch (e: Exception) {
                    log.warn("deliberation for {} failed: {}", source.symbol, e.javaClass.simpleName)
                    false
                }
            if (done) completed++ else closed++
        }
        status.record(
            AgentStatusBoard.DeliberationScan(now, true, waiting.size, jobs.size, completed, closed, waiting.size - eligible.size, null),
        )
        return DeliberationReport(waiting.size, jobs.size, completed, closed)
    }

    /** 모의 보유와 계좌 보유(의견의 P1 등급과 같다). 읽지 못한 출처는 비어 있는 것으로 본다. */
    private fun heldSymbols(): Set<Pair<com.traid.common.Market, Symbol?>> {
        val out = mutableSetOf<Pair<com.traid.common.Market, Symbol?>>()
        runCatching { trading.positions() }.getOrDefault(emptyList()).forEach { p ->
            runCatching { Symbol(p.symbol) }.getOrNull()?.let { out += p.market to it }
        }
        runCatching { account.holdings() }.getOrDefault(emptyList()).forEach { out += it.market to it.symbol }
        return out
    }

    /** 협의 하나를 끝까지 진행한다. 최종을 저장했으면 true, 닫혔으면 false. */
    private fun deliberate(
        source: AgentMessage,
        work: AgentWork,
        facts: OpinionSnapshotBuilder.Facts,
    ): Boolean {
        val trigger = source.triggerClusterId ?: return false
        val symbol = source.symbol ?: return false
        val consumed =
            source.inputs
                .filter { it.kind == InputKind.TRIGGER_CLUSTER }
                .mapNotNull { runCatching { UUID.fromString(it.ref) }.getOrNull() }
                .distinct()
        val triggerCluster = clusters.clusters(listOf(trigger)).firstOrNull() ?: return false
        val snapshot = snapshots.build(symbol, source.market, trigger, (consumed + trigger).toSet(), facts)
        val ctx =
            DeliberationContext(
                deliberationId = UUID.randomUUID(),
                modelId = llm.modelId,
                snapshot = snapshot,
                triggerClusterId = trigger,
                consumedClusterIds = consumed,
                triggerFirstPublishedAt = triggerCluster.firstPublishedAt,
                threshold = settings.opinionThreshold,
                lateAfter = settings.trigger.lateAfter,
            )
        val ref = trigger.toString()

        // 1. 초안
        val draftUser = snapshot.toMap()
        val draftHash = hash(draftUser)
        val draftCall = call(opinionPrompt, AgentKind.TRADE_OPINION, work, draftUser, source, ref, draftHash) ?: return false
        val draft = DeliberatedOpinion.from(draftCall.valid)
        val draftMessage = ctx.draft(UUID.randomUUID(), draft, draftCall.latencyMs, clock.instant())
        if (!save(draftMessage, opinionPrompt, AgentKind.TRADE_OPINION, ref, draftHash)) return false

        // 2. 검토 (초안의 필드만, 글 없음)
        val reviewUser = ReviewInput(snapshot, draft).toMap()
        val reviewHash = hash(reviewUser)
        val reviewCall = call(reviewPrompt, AgentKind.OPINION_REVIEW, work, reviewUser, source, ref, reviewHash) ?: return false
        val review =
            OpinionReview.from(reviewCall.valid) ?: run {
                // NONE이 다른 반박과 섞였다: 스키마 위반으로 버린다(고쳐서 살리지 않는다).
                caller.reject(
                    AgentKind.OPINION_REVIEW,
                    reviewPrompt,
                    source.market,
                    symbol,
                    ref,
                    reviewHash,
                    RejectionReason.SCHEMA_INVALID,
                    reviewCall.raw,
                )
                return false
            }
        val reviewMessage = ctx.review(UUID.randomUUID(), draftMessage.id, draft, review, reviewCall.latencyMs, clock.instant())
        if (!save(reviewMessage, reviewPrompt, AgentKind.OPINION_REVIEW, ref, reviewHash)) return false

        // 반박도 요청도 없으면 최종을 부르지 않고 초안을 그대로 최종으로 삼는다.
        if (review.copyDraft) {
            val input = FinalInput(snapshot, draft, review, null)
            val final = ctx.final(UUID.randomUUID(), reviewMessage.id, draft, input, true, null, clock.instant())
            return save(final, opinionPrompt, AgentKind.TRADE_OPINION, ref, hash(input.toMap()))
        }

        // 3. 되묻기 (코드, 허용 목록 안에서 하나)
        val followUp = followUps.run(review.requests, symbol, source.market, clock.instant(), work, ref)

        // 4. 최종
        val input = FinalInput(snapshot, draft, review, followUp)
        val finalUser = input.toMap()
        val finalHash = hash(finalUser)
        val finalCall = call(opinionPrompt, AgentKind.TRADE_OPINION, work, finalUser, source, ref, finalHash) ?: return false
        val final = DeliberatedOpinion.from(finalCall.valid)
        if (!DeliberatedOpinion.finalAllowed(draft, final)) {
            // 설득으로 확률이 부풀지 않게: 초안보다 0.10 넘게 오르거나, 방향이 바뀌었는데 확률이 초안보다 높으면 버린다.
            caller.reject(
                AgentKind.TRADE_OPINION,
                opinionPrompt,
                source.market,
                symbol,
                ref,
                finalHash,
                RejectionReason.OUT_OF_RANGE,
                finalCall.raw,
            )
            return false
        }
        val finalMessage = ctx.final(UUID.randomUUID(), reviewMessage.id, final, input, false, finalCall.latencyMs, clock.instant())
        return save(finalMessage, opinionPrompt, AgentKind.TRADE_OPINION, ref, finalHash)
    }

    private fun call(
        prompt: AgentPrompt,
        agent: AgentKind,
        work: AgentWork,
        user: Map<String, Any?>,
        source: AgentMessage,
        ref: String,
        inputHash: String,
    ): AgentCall.Ok? = caller.call(agent, prompt, work, user, source.market, source.symbol, ref, inputHash) as? AgentCall.Ok

    /** 메시지 하나를 넣는다(메시지와 입력 링크는 한 트랜잭션). 넣지 못하면 협의는 닫힌다. */
    private fun save(
        message: AgentMessage,
        prompt: AgentPrompt,
        agent: AgentKind,
        ref: String,
        inputHash: String,
    ): Boolean =
        try {
            // 유일 인덱스(협의 안의 단계, 묶음마다 최종 하나)에 걸리면 다른 실행이 먼저 끝냈다.
            messages.insert(message)
        } catch (e: Exception) {
            log.warn("deliberation step {} not saved for {}: {}", message.step, message.symbol, e.javaClass.simpleName)
            caller.reject(agent, prompt, message.market, message.symbol, ref, inputHash, RejectionReason.SAVE_FAILED, null)
            false
        }

    private fun hash(user: Map<String, Any?>) = sha256Hex(CanonicalJson.write(user))
}
