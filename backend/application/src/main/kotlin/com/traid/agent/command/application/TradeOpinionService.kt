package com.traid.agent.command.application

import com.traid.account.query.AccountQuery
import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.service.CanonicalJson
import com.traid.agent.command.domain.service.OpinionTriggerPolicy
import com.traid.agent.command.domain.vo.AgentKind
import com.traid.agent.command.domain.vo.AgentPrompts
import com.traid.agent.command.domain.vo.DisclosureAssessment
import com.traid.agent.command.domain.vo.EventKind
import com.traid.agent.command.domain.vo.OpinionInputSnapshot
import com.traid.agent.command.domain.vo.OpinionJob
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.SymbolPriority
import com.traid.agent.command.domain.vo.TradeOpinion
import com.traid.agent.command.domain.vo.TriggerCandidate
import com.traid.agent.command.domain.vo.TriggerDisclosure
import com.traid.agent.command.domain.vo.TriggerJudgment
import com.traid.agent.command.domain.vo.TriggerPlan
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.market.query.IndexConstituentQuery
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import com.traid.trading.query.PositionView
import com.traid.trading.query.TradingQuery
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class OpinionReport(
    val plan: TriggerPlan?,
    val saved: Int,
    val rejected: Int,
    val skippedDisabled: Boolean = false,
)

/**
 * 매매 의견 (ADR-0021 5·8절). 판정이나 공시 판정이 저장되면 같은 프로세스의 이벤트가 깨우고, 기준은 1분마다 도는 이 훑기다:
 * 아직 의견을 부르지 않은 NEW 묶음 가운데 트리거 조건을 채운 것을 [OpinionTriggerPolicy]로 고르고, 정해진 필드만 담은 입력으로 로컬 LLM을 부른다.
 * 의견은 주문이 아니다. 엔진은 계약 뷰로 읽고 규칙이 정한다(ADR-0005).
 */
class TradeOpinionService(
    private val llm: AgentLlm,
    private val clusters: EventClusterQuery,
    private val judgments: JudgmentQuery,
    private val snapshots: OpinionSnapshotBuilder,
    private val account: AccountQuery,
    private val trading: TradingQuery,
    private val index: IndexConstituentQuery,
    private val messages: AgentMessageRepository,
    private val rejections: AgentRejectionRepository,
    private val settings: AgentSettings,
    private val clock: Clock,
    private val status: AgentStatusBoard = AgentStatusBoard(),
) {
    private val log = LoggerFactory.getLogger(TradeOpinionService::class.java)
    private val caller = AgentCaller(llm, rejections, clock)
    private val prompt = AgentPrompts.OPINION
    private val running = AtomicBoolean(false)

    /** 한 번 훑는다. 이미 도는 중이면(이벤트와 주기가 겹침) 건너뛴다. */
    fun scan(): OpinionReport {
        if (!running.compareAndSet(false, true)) return OpinionReport(null, 0, 0)
        try {
            return scanOnce()
        } finally {
            running.set(false)
        }
    }

    private fun scanOnce(): OpinionReport {
        val now = clock.instant()
        if (!llm.enabled) {
            status.record(AgentStatusBoard.OpinionScan(now, false, null, 0, 0, null))
            return OpinionReport(null, 0, 0, skippedDisabled = true)
        }
        val ctx =
            try {
                context(now)
            } catch (e: Exception) {
                log.warn("opinion scan could not read its inputs: {}", e.javaClass.simpleName)
                status.record(AgentStatusBoard.OpinionScan(now, true, null, 0, 0, e.javaClass.simpleName))
                return OpinionReport(null, 0, 0)
            }
        val plan = OpinionTriggerPolicy.plan(ctx.candidates, ctx.lastOpinionAt, now, settings.trigger)
        var saved = 0
        var rejected = 0
        for (job in plan.jobs) {
            try {
                if (runJob(job, ctx)) saved++ else rejected++
            } catch (e: Exception) {
                rejected++
                log.warn("opinion job for {} failed: {}", job.symbol, e.javaClass.simpleName)
            }
        }
        status.record(AgentStatusBoard.OpinionScan(now, true, plan, saved, rejected, null))
        return OpinionReport(plan, saved, rejected)
    }

    /** 훑기 한 번에 쓰는 사실. 순서: 묶음, 소비 여부, 판정, 공시 판정, 우선순위, 다시 한 횟수, 최근 의견 시각. */
    private inner class Context(
        val candidates: List<TriggerCandidate>,
        val lastOpinionAt: Map<Pair<Market, Symbol>, Instant>,
        val facts: OpinionSnapshotBuilder.Facts,
    )

    private fun context(now: Instant): Context {
        val opened =
            clusters
                .openedSince(now.minus(CANDIDATE_WINDOW), marketWide = false)
                .filter { it.symbol != null }
        val consumed = if (opened.isEmpty()) emptySet() else messages.consumedTriggerClusters(opened.map { it.id })
        val fresh = opened.filter { it.id !in consumed }
        val primary = judgments.primaryModelId()
        val newsFirst = fresh.filter { it.kind == ClusterKindView.NEWS }.map { it.firstArticleId }
        val judged = if (newsFirst.isEmpty()) emptyMap() else judgments.forArticles(newsFirst)
        val disclosureFirst = fresh.filter { it.kind == ClusterKindView.DISCLOSURE }.map { it.firstArticleId }
        val assessed = if (disclosureFirst.isEmpty()) emptyList() else messages.disclosuresFor(disclosureFirst)
        val positions = runCatching { trading.positions() }.getOrDefault(emptyList())
        val priorities = priorities(positions)
        // 다시 한 횟수는 이 프롬프트 버전의 것만 센다(그림자 협의가 버린 출력은 한 번짜리 의견의 횟수를 쓰지 않는다).
        val attempts = if (fresh.isEmpty()) emptyMap() else rejections.attemptsFor(setOf(prompt.version), fresh.map { it.id.toString() })
        val candidates =
            fresh.map { c ->
                val symbol = c.symbol!!
                TriggerCandidate(
                    clusterId = c.id,
                    symbol = symbol,
                    market = c.market,
                    kind = if (c.kind == ClusterKindView.NEWS) EventKind.NEWS else EventKind.DISCLOSURE,
                    firstArticleId = c.firstArticleId,
                    firstPublishedAt = c.firstPublishedAt,
                    backfill = c.firstBackfill,
                    priority = priorities[c.market to symbol],
                    judgment = snapshots.primaryJudgment(judged[c.firstArticleId], primary, c)?.let(::triggerJudgment),
                    disclosure = snapshots.disclosureOf(assessed, c)?.let(::triggerDisclosure),
                    attempts = attempts[c.id.toString()] ?: 0,
                )
            }
        val last = messages.latestOpinionAt(candidates.map { it.market to it.symbol }.distinct())
        return Context(candidates, last, snapshots.facts(now, positions))
    }

    /** 우선순위 등급: 모의 보유 > 계좌 보유 > 관심 종목 > 지수 구성 종목. 읽지 못한 출처는 비어 있는 것으로 본다. */
    private fun priorities(positions: List<PositionView>): Map<Pair<Market, Symbol>, SymbolPriority> {
        val out = linkedMapOf<Pair<Market, Symbol>, SymbolPriority>()

        fun put(
            key: Pair<Market, Symbol>,
            p: SymbolPriority,
        ) {
            val current = out[key]
            if (current == null || p.ordinal < current.ordinal) out[key] = p
        }
        runCatching { index.tradableMembers() }
            .getOrDefault(
                emptyList(),
            ).forEach { put(it.market to it.symbol, SymbolPriority.INDEX_MEMBER) }
        runCatching { account.watchlist() }.getOrDefault(emptyList()).forEach { put(it.market to it.symbol, SymbolPriority.WATCHLIST) }
        runCatching { account.holdings() }.getOrDefault(emptyList()).forEach { put(it.market to it.symbol, SymbolPriority.ACCOUNT_HOLDING) }
        positions.forEach { p -> runCatching { Symbol(p.symbol) }.getOrNull()?.let { put(p.market to it, SymbolPriority.PAPER_HOLDING) } }
        return out
    }

    private fun triggerJudgment(j: JudgmentView) = TriggerJudgment(j.id, snapshots.direction(j.verdict), j.probability, j.withheld, j.late)

    private fun triggerDisclosure(m: AgentMessage): TriggerDisclosure? {
        val d = DisclosureAssessment.fromPayload(m.payload) ?: return null
        return TriggerDisclosure(m.id, m.probability, m.withheld, d.materiality)
    }

    /** 의견 하나를 만든다. 저장했으면 true. */
    private fun runJob(
        job: OpinionJob,
        ctx: Context,
    ): Boolean {
        val snapshot = snapshot(job, ctx)
        val user = snapshot.toMap()
        val hash = com.traid.common.sha256Hex(CanonicalJson.write(user))
        val work =
            if (job.priority == SymbolPriority.PAPER_HOLDING ||
                job.priority == SymbolPriority.ACCOUNT_HOLDING
            ) {
                AgentWork.OPINION_HELD
            } else {
                AgentWork.OPINION_OTHER
            }
        val ref = job.trigger.clusterId.toString()
        return when (val r = caller.call(AgentKind.TRADE_OPINION, prompt, work, user, job.market, job.symbol, ref, hash)) {
            is AgentCall.Rejected -> false
            is AgentCall.Ok -> {
                val message =
                    TradeOpinion.message(
                        UUID.randomUUID(),
                        TradeOpinion.from(r.valid),
                        llm.modelId,
                        snapshot,
                        job.trigger.clusterId,
                        job.pending.map { it.clusterId },
                        job.trigger.firstPublishedAt,
                        settings.opinionThreshold,
                        settings.trigger.lateAfter,
                        r.latencyMs,
                        clock.instant(),
                    )
                try {
                    // 유일 인덱스(ux_agent_input_trigger)가 한 묶음이 의견을 두 번 부르는 것을 막는다. 걸리면 다른 실행이 먼저 소비했다.
                    messages.insert(message)
                } catch (e: Exception) {
                    log.warn("opinion not saved for {}: {}", job.symbol, e.javaClass.simpleName)
                    caller.reject(AgentKind.TRADE_OPINION, prompt, job.market, job.symbol, ref, hash, RejectionReason.SAVE_FAILED, null)
                    false
                }
            }
        }
    }

    /** 의견의 입력: 모두 코드가 계산한 값이다. 기사 글과 다른 에이전트의 근거는 넣지 않는다. 이전 의견도 넣지 않는다. */
    private fun snapshot(
        job: OpinionJob,
        ctx: Context,
    ): OpinionInputSnapshot =
        snapshots.build(job.symbol, job.market, job.trigger.clusterId, job.clusters.map { it.clusterId }.toSet(), ctx.facts)

    companion object {
        /** 대기열 후보를 찾는 기간. 늦음 기준(6시간)보다 넉넉하게 두고, 늦은 것은 정책이 센다. */
        val CANDIDATE_WINDOW: Duration = Duration.ofHours(24)
    }
}
