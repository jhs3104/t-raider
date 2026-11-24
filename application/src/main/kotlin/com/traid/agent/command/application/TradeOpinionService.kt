package com.traid.agent.command.application

import com.traid.account.query.AccountQuery
import com.traid.agent.command.domain.AgentKind
import com.traid.agent.command.domain.AgentMessage
import com.traid.agent.command.domain.AgentMessageRepository
import com.traid.agent.command.domain.AgentPrompts
import com.traid.agent.command.domain.AgentRejectionRepository
import com.traid.agent.command.domain.CanonicalJson
import com.traid.agent.command.domain.DisclosureAssessment
import com.traid.agent.command.domain.DisclosureFacts
import com.traid.agent.command.domain.EventFacts
import com.traid.agent.command.domain.EventKind
import com.traid.agent.command.domain.EventRole
import com.traid.agent.command.domain.HoldingExitPolicy
import com.traid.agent.command.domain.HoldingFacts
import com.traid.agent.command.domain.JudgmentCounts
import com.traid.agent.command.domain.JudgmentDirection
import com.traid.agent.command.domain.JudgmentFacts
import com.traid.agent.command.domain.MoodFacts
import com.traid.agent.command.domain.MoodState
import com.traid.agent.command.domain.OpinionInputSnapshot
import com.traid.agent.command.domain.OpinionJob
import com.traid.agent.command.domain.OpinionTriggerPolicy
import com.traid.agent.command.domain.RejectionReason
import com.traid.agent.command.domain.SymbolPriority
import com.traid.agent.command.domain.TradeOpinion
import com.traid.agent.command.domain.TriggerCandidate
import com.traid.agent.command.domain.TriggerDisclosure
import com.traid.agent.command.domain.TriggerJudgment
import com.traid.agent.command.domain.TriggerPlan
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.IndexConstituentQuery
import com.traid.market.query.MarketQuery
import com.traid.news.query.ClusterKindView
import com.traid.news.query.ClusterRoleView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import com.traid.trading.query.PositionView
import com.traid.trading.query.TradingQuery
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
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
    private val market: MarketQuery,
    private val names: () -> Map<Symbol, String>,
    private val account: AccountQuery,
    private val trading: TradingQuery,
    private val index: IndexConstituentQuery,
    private val messages: AgentMessageRepository,
    private val rejections: AgentRejectionRepository,
    private val calendar: MarketCalendar,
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
        val now: Instant,
        val primaryModel: String,
        val candidates: List<TriggerCandidate>,
        val lastOpinionAt: Map<Pair<Market, Symbol>, Instant>,
        val positions: List<PositionView>,
        val primaryJudgments5d: List<JudgmentView>,
        val repeatPairs: Set<Pair<UUID, Symbol>>,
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
        val attempts = if (fresh.isEmpty()) emptyMap() else rejections.attempts(AgentKind.TRADE_OPINION, fresh.map { it.id.toString() })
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
                    judgment = primaryJudgment(judged[c.firstArticleId], primary, c)?.let(::triggerJudgment),
                    disclosure = disclosureOf(assessed, c)?.let(::triggerDisclosure),
                    attempts = attempts[c.id.toString()] ?: 0,
                )
            }
        val last = messages.latestOpinionAt(candidates.map { it.market to it.symbol }.distinct())
        val since5d = now.minus(Duration.ofDays(RECENT_JUDGMENT_CALENDAR_DAYS))
        val recent = runCatching { judgments.primaryStockJudgmentsSince(since5d, now) }.getOrDefault(emptyList())
        val repeats =
            runCatching { clusters.membershipsOf(recent.map { it.articleId }.distinct()) }
                .getOrDefault(emptyList())
                .filter { it.role == ClusterRoleView.REPEAT && it.symbol != null }
                .map { it.articleId to it.symbol!! }
                .toSet()
        return Context(now, primary, candidates, last, positions, recent, repeats)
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

    private fun primaryJudgment(
        list: List<JudgmentView>?,
        primary: String,
        c: EventClusterView,
    ): JudgmentView? =
        list
            ?.filter { it.modelId == primary && it.targetSymbol == c.symbol && it.targetMarket == c.market }
            ?.maxWithOrNull(compareBy<JudgmentView> { it.judgedAt }.thenBy { it.id })

    private fun disclosureOf(
        assessed: List<AgentMessage>,
        c: EventClusterView,
    ): AgentMessage? =
        assessed
            .filter {
                it.subjectArticleId == c.firstArticleId && it.symbol == c.symbol && it.market == c.market && it.modelId == llm.modelId
            }.maxWithOrNull(compareBy<AgentMessage> { it.createdAt }.thenBy { it.id })

    private fun triggerJudgment(j: JudgmentView) = TriggerJudgment(j.id, direction(j.verdict), j.probability, j.withheld, j.late)

    private fun triggerDisclosure(m: AgentMessage): TriggerDisclosure? {
        val d = DisclosureAssessment.fromPayload(m.payload) ?: return null
        return TriggerDisclosure(m.id, m.probability, m.withheld, d.materiality)
    }

    private fun direction(v: VerdictView) =
        when (v) {
            VerdictView.POSITIVE -> JudgmentDirection.POSITIVE
            VerdictView.NEGATIVE -> JudgmentDirection.NEGATIVE
            VerdictView.NEUTRAL -> JudgmentDirection.NEUTRAL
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
    ): OpinionInputSnapshot {
        val now = ctx.now
        val symbol = job.symbol
        val m = job.market
        val jobIds = job.clusters.map { it.clusterId }.toSet()
        val recent =
            runCatching {
                clusters.recentForSymbol(
                    symbol,
                    m,
                    now.minus(OpinionInputSnapshot.EVENTS_WINDOW),
                    OpinionInputSnapshot.MAX_EVENTS,
                )
            }.getOrDefault(emptyList())
        val jobClusters = clusters.clusters(jobIds)
        val all =
            (jobClusters + recent.filter { it.id !in jobIds })
                .distinctBy { it.id }
                .take(OpinionInputSnapshot.MAX_EVENTS)
        val newsFirst = all.filter { it.kind == ClusterKindView.NEWS }.map { it.firstArticleId }
        val judged = if (newsFirst.isEmpty()) emptyMap() else judgments.forArticles(newsFirst)
        val disclosureFirst = all.filter { it.kind == ClusterKindView.DISCLOSURE }.map { it.firstArticleId }
        val assessed = if (disclosureFirst.isEmpty()) emptyList() else messages.disclosuresFor(disclosureFirst)
        val events =
            all
                .map { c ->
                    val role =
                        when (c.id) {
                            job.trigger.clusterId -> EventRole.TRIGGER
                            in jobIds -> EventRole.PENDING
                            else -> EventRole.RECENT
                        }
                    if (c.kind == ClusterKindView.NEWS) {
                        val j = primaryJudgment(judged[c.firstArticleId], ctx.primaryModel, c)
                        EventFacts(c.id, EventKind.NEWS, role, c.firstPublishedAt, c.articleCount, judgment = j?.let(::judgmentFacts))
                    } else {
                        val d = disclosureOf(assessed, c)
                        EventFacts(
                            c.id,
                            EventKind.DISCLOSURE,
                            role,
                            c.firstPublishedAt,
                            c.articleCount,
                            disclosure = d?.let(::disclosureFacts),
                        )
                    }
                }.sortedWith(compareBy<EventFacts> { it.role.ordinal }.thenByDescending { it.firstPublishedAt })
        return OpinionInputSnapshot(
            symbol = symbol,
            market = m,
            name = nameOf(symbol),
            asOf = now,
            holding = holding(ctx.positions, symbol, m, now),
            events = events,
            recentJudgments5d = recentCounts(ctx, symbol, m, now),
            chart = chart(symbol, m, now),
            mood = mood(m, now),
        )
    }

    private fun judgmentFacts(j: JudgmentView) =
        JudgmentFacts(
            j.id,
            if (j.withheld) null else direction(j.verdict),
            if (j.withheld) null else j.probability.toDouble(),
            j.withheld,
            j.modelId,
        )

    private fun disclosureFacts(m: AgentMessage): DisclosureFacts? {
        val d = DisclosureAssessment.fromPayload(m.payload) ?: return null
        return DisclosureFacts(
            m.id,
            if (m.withheld) null else d.impact,
            if (m.withheld) null else m.probability.toDouble(),
            d.category,
            d.materiality,
            m.withheld,
        )
    }

    private fun nameOf(symbol: Symbol): String {
        val n = runCatching { names()[symbol] }.getOrNull()?.trim()
        return (if (n.isNullOrEmpty()) symbol.value else n).take(OpinionInputSnapshot.NAME_MAX)
    }

    /** 모의 보유 종목이 기준이다. 계좌(토스) 보유는 우선순위에만 쓴다. */
    private fun holding(
        positions: List<PositionView>,
        symbol: Symbol,
        m: Market,
        now: Instant,
    ): HoldingFacts {
        val p = positions.firstOrNull { it.market == m && it.symbol == symbol.value } ?: return HoldingFacts(false)
        val entry = MarketSessions.tradingDateOf(m, p.openedAt)
        val today = MarketSessions.tradingDateOf(m, now)
        var days = 0
        var d = entry.plusDays(1)
        while (!d.isAfter(today) && days < MAX_HELD_COUNT) {
            if (runCatching { calendar.isTradingDay(m, d) }.getOrDefault(true)) days++
            d = d.plusDays(1)
        }
        return HoldingFacts(
            true,
            days,
            p.returnPct?.toDouble(),
            if (p.exitPolicy == "LEVEL") HoldingExitPolicy.LEVEL else HoldingExitPolicy.FIXED,
        )
    }

    /** 최근 5거래일 동안 그 종목에 대한 주 판정자의 판정 수(반복 기사 제외, 소급 제외). */
    private fun recentCounts(
        ctx: Context,
        symbol: Symbol,
        m: Market,
        now: Instant,
    ): JudgmentCounts {
        val from = fiveTradingDaysAgo(m, now)
        val list =
            ctx.primaryJudgments5d.filter {
                it.targetSymbol == symbol &&
                    it.targetMarket == m &&
                    !it.backfill &&
                    !MarketSessions.tradingDateOf(m, it.publishedAt).isBefore(from) &&
                    (it.articleId to symbol) !in ctx.repeatPairs
            }
        val decided = list.filter { !it.withheld }
        return JudgmentCounts(
            decided.count { it.verdict == VerdictView.POSITIVE },
            decided.count { it.verdict == VerdictView.NEGATIVE },
            decided.count { it.verdict == VerdictView.NEUTRAL },
            list.count { it.withheld },
        )
    }

    private fun fiveTradingDaysAgo(
        m: Market,
        now: Instant,
    ): LocalDate {
        var d = MarketSessions.tradingDateOf(m, now)
        var counted = 0
        var guard = 0
        while (counted < RECENT_TRADING_DAYS - 1 && guard < RECENT_JUDGMENT_CALENDAR_DAYS) {
            d = d.minusDays(1)
            guard++
            if (runCatching { calendar.isTradingDay(m, d) }.getOrDefault(true)) counted++
        }
        return d
    }

    private fun chart(
        symbol: Symbol,
        m: Market,
        now: Instant,
    ) = runCatching {
        val today = MarketSessions.tradingDateOf(m, now)
        ChartFactsCalculator.compute(m, market.dailyBars(symbol, m, today.minusDays(CHART_CALENDAR_DAYS), today), now)
    }.getOrNull()

    private fun mood(
        m: Market,
        now: Instant,
    ): MoodFacts? {
        val msg = runCatching { messages.latestMood(m, now) }.getOrNull() ?: return null
        val state = MoodState.fromWire(msg.label) ?: return null
        return MoodFacts(msg.id, state, msg.probability.toDouble(), msg.sessionDate ?: return null)
    }

    companion object {
        /** 대기열 후보를 찾는 기간. 늦음 기준(6시간)보다 넉넉하게 두고, 늦은 것은 정책이 센다. */
        val CANDIDATE_WINDOW: Duration = Duration.ofHours(24)
        private const val RECENT_TRADING_DAYS = 5
        private const val RECENT_JUDGMENT_CALENDAR_DAYS = 14L
        private const val CHART_CALENDAR_DAYS = 120L
        private const val MAX_HELD_COUNT = 400
    }
}
