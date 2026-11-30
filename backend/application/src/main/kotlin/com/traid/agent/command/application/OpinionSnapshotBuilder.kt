package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.vo.DisclosureAssessment
import com.traid.agent.command.domain.vo.DisclosureFacts
import com.traid.agent.command.domain.vo.EventFacts
import com.traid.agent.command.domain.vo.EventKind
import com.traid.agent.command.domain.vo.EventRole
import com.traid.agent.command.domain.vo.HoldingExitPolicy
import com.traid.agent.command.domain.vo.HoldingFacts
import com.traid.agent.command.domain.vo.JudgmentCounts
import com.traid.agent.command.domain.vo.JudgmentDirection
import com.traid.agent.command.domain.vo.JudgmentFacts
import com.traid.agent.command.domain.vo.MoodFacts
import com.traid.agent.command.domain.vo.MoodState
import com.traid.agent.command.domain.vo.OpinionInputSnapshot
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.MarketQuery
import com.traid.news.query.ClusterKindView
import com.traid.news.query.ClusterRoleView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import com.traid.trading.query.PositionView
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * 매매 의견의 입력(`OpinionInputSnapshot`, ADR-0021 5절)을 만든다. 한 번짜리 의견과 협의(ADR-0022)가 같은 코드로 같은 모양의 입력을 만든다.
 * 모두 코드가 계산한 값이다. 기사 글과 다른 에이전트의 근거는 넣지 않는다. 이전 의견도 넣지 않는다.
 */
class OpinionSnapshotBuilder(
    private val clusters: EventClusterQuery,
    private val judgments: JudgmentQuery,
    private val market: MarketQuery,
    private val names: () -> Map<Symbol, String>,
    private val messages: AgentMessageRepository,
    private val calendar: MarketCalendar,
    /** 공시 판정을 낸 로컬 LLM의 모델 ID(같은 모델의 공시 판정만 싣는다). */
    private val llmModelId: () -> String,
) {
    /** 한 번의 훑기에서 여러 종목이 함께 쓰는 사실. */
    class Facts(
        val now: Instant,
        val primaryModel: String,
        val positions: List<PositionView>,
        val primaryJudgments5d: List<JudgmentView>,
        val repeatPairs: Set<Pair<UUID, Symbol>>,
    )

    fun facts(
        now: Instant,
        positions: List<PositionView>,
    ): Facts {
        val primary = judgments.primaryModelId()
        val since5d = now.minus(Duration.ofDays(RECENT_JUDGMENT_CALENDAR_DAYS))
        val recent = runCatching { judgments.primaryStockJudgmentsSince(since5d, now) }.getOrDefault(emptyList())
        val repeats =
            runCatching { clusters.membershipsOf(recent.map { it.articleId }.distinct()) }
                .getOrDefault(emptyList())
                .filter { it.role == ClusterRoleView.REPEAT && it.symbol != null }
                .map { it.articleId to it.symbol!! }
                .toSet()
        return Facts(now, primary, positions, recent, repeats)
    }

    fun primaryJudgment(
        list: List<JudgmentView>?,
        primary: String,
        c: EventClusterView,
    ): JudgmentView? =
        list
            ?.filter { it.modelId == primary && it.targetSymbol == c.symbol && it.targetMarket == c.market }
            ?.maxWithOrNull(compareBy<JudgmentView> { it.judgedAt }.thenBy { it.id })

    fun disclosureOf(
        assessed: List<AgentMessage>,
        c: EventClusterView,
    ): AgentMessage? {
        val model = llmModelId()
        return assessed
            .filter {
                it.subjectArticleId == c.firstArticleId && it.symbol == c.symbol && it.market == c.market && it.modelId == model
            }.maxWithOrNull(compareBy<AgentMessage> { it.createdAt }.thenBy { it.id })
    }

    fun direction(v: VerdictView) =
        when (v) {
            VerdictView.POSITIVE -> JudgmentDirection.POSITIVE
            VerdictView.NEGATIVE -> JudgmentDirection.NEGATIVE
            VerdictView.NEUTRAL -> JudgmentDirection.NEUTRAL
        }

    /**
     * 종목 하나의 입력. [triggerClusterId]가 이 의견을 부른 묶음이고 [jobClusterIds]는 그것과 쉬는 시간에 함께 모인 묶음(부른 묶음 포함)이다.
     */
    fun build(
        symbol: Symbol,
        m: Market,
        triggerClusterId: UUID,
        jobClusterIds: Set<UUID>,
        facts: Facts,
    ): OpinionInputSnapshot {
        val now = facts.now
        val recent =
            runCatching {
                clusters.recentForSymbol(
                    symbol,
                    m,
                    now.minus(OpinionInputSnapshot.EVENTS_WINDOW),
                    OpinionInputSnapshot.MAX_EVENTS,
                )
            }.getOrDefault(emptyList())
        val jobClusters = clusters.clusters(jobClusterIds)
        val all =
            (jobClusters + recent.filter { it.id !in jobClusterIds })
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
                            triggerClusterId -> EventRole.TRIGGER
                            in jobClusterIds -> EventRole.PENDING
                            else -> EventRole.RECENT
                        }
                    if (c.kind == ClusterKindView.NEWS) {
                        val j = primaryJudgment(judged[c.firstArticleId], facts.primaryModel, c)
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
            holding = holding(facts.positions, symbol, m, now),
            events = events,
            recentJudgments5d = recentCounts(facts, symbol, m, now),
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

    /** 공시 판정 메시지를 의견 입력의 사실로. 판단 보류면 방향과 확률을 싣지 않는다. */
    fun disclosureFacts(m: AgentMessage): DisclosureFacts? {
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
        facts: Facts,
        symbol: Symbol,
        m: Market,
        now: Instant,
    ): JudgmentCounts {
        val from = fiveTradingDaysAgo(m, now)
        val list =
            facts.primaryJudgments5d.filter {
                it.targetSymbol == symbol &&
                    it.targetMarket == m &&
                    !it.backfill &&
                    !MarketSessions.tradingDateOf(m, it.publishedAt).isBefore(from) &&
                    (it.articleId to symbol) !in facts.repeatPairs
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
        private const val RECENT_TRADING_DAYS = 5
        private const val RECENT_JUDGMENT_CALENDAR_DAYS = 14L
        const val CHART_CALENDAR_DAYS = 120L
        private const val MAX_HELD_COUNT = 400
    }
}
