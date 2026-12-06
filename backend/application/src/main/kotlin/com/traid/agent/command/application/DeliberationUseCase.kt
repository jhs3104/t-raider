package com.traid.agent.command.application

import com.traid.account.query.AccountQuery
import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.repository.AgentRejectionRepository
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
import com.traid.common.CanonicalJson
import com.traid.common.Symbol
import com.traid.common.sha256Hex
import com.traid.news.query.EventClusterQuery
import com.traid.trading.query.PaperBookView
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
 * 협의(ADR-0022). 한 번짜리 의견(`opinion-v2`)이 협의를 부르고, 2단계부터 엔진은 협의의 최종(`opinion-v3`)을 쓴다.
 * 협의는 묶음을 소비하지 않으므로 같은 묶음으로 v2와 v3를 나란히 잴 수 있다.
 * 검토나 최종이 실패하면 협의는 닫히고 최종을 만들지 않는다. 근거(reasons)는 어떤 프롬프트에도 넣지 않는다.
 */
class DeliberationUseCase(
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
    private val log = LoggerFactory.getLogger(DeliberationUseCase::class.java)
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
        val jobs =
            eligible
                .sortedWith(compareBy<AgentMessage>({ !held.contains(it.market to it.symbol) }, { it.createdAt }, { it.id }))
                .take(settings.deliberationMaxPerCycle)
        val facts =
            if (jobs.isEmpty()) {
                null
            } else {
                snapshots.facts(
                    now,
                    runCatching {
                        trading.positions(PaperBookView.RULES)
                    }.getOrDefault(emptyList()),
                )
            }
        var completed = 0
        var closed = 0
        for (source in jobs) {
            // 그림자 단계(ADR-0022 8절)에서는 협의를 엔진이 쓰지 않으므로 가장 낮은 등급으로 부른다. 한 번짜리 의견(P1)과 공시 판정(P2)을 앞지르지 않게.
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

    private fun heldSymbols(): Set<Pair<com.traid.common.Market, Symbol?>> {
        val out = mutableSetOf<Pair<com.traid.common.Market, Symbol?>>()
        runCatching { trading.positions(PaperBookView.RULES) }.getOrDefault(emptyList()).forEach { p ->
            runCatching { Symbol(p.symbol) }.getOrNull()?.let { out += p.market to it }
        }
        runCatching { account.holdings() }.getOrDefault(emptyList()).forEach { out += it.market to it.symbol }
        return out
    }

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
                // NONE이 다른 반박과 섞이면 스키마 위반으로 버린다(고쳐서 살리지 않는다).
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

        if (review.copyDraft) {
            val input = FinalInput(snapshot, draft, review, null)
            val final = ctx.final(UUID.randomUUID(), reviewMessage.id, draft, input, true, null, clock.instant())
            return save(final, opinionPrompt, AgentKind.TRADE_OPINION, ref, hash(input.toMap()))
        }

        val followUp = followUps.run(review.requests, symbol, source.market, clock.instant(), work, ref)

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
