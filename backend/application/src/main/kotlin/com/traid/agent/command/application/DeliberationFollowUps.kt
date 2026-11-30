package com.traid.agent.command.application

import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.vo.AgentPrompts
import com.traid.agent.command.domain.vo.FollowUpFacts
import com.traid.agent.command.domain.vo.FollowUpRequest
import com.traid.agent.command.domain.vo.FollowUpStatus
import com.traid.agent.command.domain.vo.LongerChartFacts
import com.traid.agent.command.domain.vo.SectorMoveFacts
import com.traid.agent.command.domain.vo.SectorScope
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.market.query.DailyBarView
import com.traid.market.query.IndexConstituentQuery
import com.traid.market.query.MarketQuery
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import java.time.Duration
import java.time.Instant

/**
 * 되묻기(ADR-0022 2절). 허용 목록 안의 요청 하나를 코드가 실행한다. 검토·의견 에이전트는 외부를 부르지 않는다.
 * 그림자 단계에서는 아무것도 저장하지 않는다. LLM은 `DISCLOSURE_CHECK`에서만 한 번 부른다.
 */
class DeliberationFollowUps(
    private val market: MarketQuery,
    private val clusters: EventClusterQuery,
    private val index: IndexConstituentQuery,
    private val messages: AgentMessageRepository,
    private val disclosures: AssessDisclosuresUseCase,
    private val llmModelId: () -> String,
) {
    fun run(
        requests: List<FollowUpRequest>,
        symbol: Symbol,
        m: Market,
        now: Instant,
        work: AgentWork,
        triggerRef: String,
    ): FollowUpFacts? {
        val (request, skipped) = FollowUpFacts.plan(requests) ?: return null
        val facts =
            runCatching {
                when (request) {
                    FollowUpRequest.DISCLOSURE_CHECK -> disclosureCheck(symbol, m, now, work, triggerRef)
                    FollowUpRequest.LONGER_CHART -> longerChart(symbol, m, now)
                    FollowUpRequest.SECTOR_MOVE -> sectorMove(symbol, m, now)
                }
            }.getOrElse { FollowUpFacts(request, FollowUpStatus.UNAVAILABLE) }
        return facts.copy(skipped = skipped)
    }

    private fun disclosureCheck(
        symbol: Symbol,
        m: Market,
        now: Instant,
        work: AgentWork,
        triggerRef: String,
    ): FollowUpFacts {
        val request = FollowUpRequest.DISCLOSURE_CHECK
        val recent =
            clusters
                .recentForSymbol(symbol, m, now.minus(DISCLOSURE_WINDOW), RECENT_LIMIT)
                .filter { it.kind == ClusterKindView.DISCLOSURE && !it.firstBackfill && !PriorClusterRule.skipAsDisclosure(it) }
        if (recent.isEmpty()) return FollowUpFacts(request, FollowUpStatus.NOTHING_FOUND)
        val assessed = messages.assessedArticles(recent.map { it.firstArticleId }, llmModelId(), AgentPrompts.DISCLOSURE.version)
        val target =
            recent
                .filter { it.firstArticleId !in assessed }
                .maxWithOrNull(compareBy({ it.firstPublishedAt }, { it.id }))
                ?: return FollowUpFacts(request, FollowUpStatus.NOTHING_FOUND)
        // 버린 출력에 되묻기 표시를 붙여 공시 판정 에이전트의 버린 출력 비율에 섞이지 않게 한다.
        val facts =
            disclosures.assessForFollowUp(target, work, FOLLOW_UP_REF_PREFIX + triggerRef)
                ?: return FollowUpFacts(request, FollowUpStatus.UNAVAILABLE)
        return FollowUpFacts(request, FollowUpStatus.DONE, disclosure = facts)
    }

    private fun longerChart(
        symbol: Symbol,
        m: Market,
        now: Instant,
    ): FollowUpFacts {
        val request = FollowUpRequest.LONGER_CHART
        val today = MarketSessions.tradingDateOf(m, now)
        val done = completed(m, market.dailyBars(symbol, m, today.minusDays(OpinionSnapshotBuilder.CHART_CALENDAR_DAYS), today), now)
        if (done.size < LONG_BARS + 1) return FollowUpFacts(request, FollowUpStatus.UNAVAILABLE)
        val window = done.takeLast(LONG_BARS)
        val close = done.last().close.toDouble()
        val base = done[done.size - 1 - LONG_BARS].close.toDouble()
        val high = window.maxOf { it.high.toDouble() }
        val low = window.minOf { it.low.toDouble() }
        val sma = window.map { it.close.toDouble() }.average()
        if (close <= 0.0 ||
            base <= 0.0 ||
            high <= 0.0 ||
            low <= 0.0 ||
            sma <= 0.0
        ) {
            return FollowUpFacts(request, FollowUpStatus.UNAVAILABLE)
        }
        return FollowUpFacts(
            request,
            FollowUpStatus.DONE,
            chart60 =
                LongerChartFacts(
                    asOfBar = done.last().date,
                    bars = LONG_BARS,
                    return60dPct = pct(close / base),
                    smaGapPct60 = pct(close / sma),
                    fromHigh60Pct = pct(close / high),
                    fromLow60Pct = pct(close / low),
                ),
        )
    }

    /** ADR-0022 2절. 같은 업종에서 비중이 큰 [PEERS]개, 업종을 모르면 그 지수에서 비중이 큰 [PEERS]개. [MIN_PEERS]개보다 적으면 `unavailable`. */
    private fun sectorMove(
        symbol: Symbol,
        m: Market,
        now: Instant,
    ): FollowUpFacts {
        val request = FollowUpRequest.SECTOR_MOVE
        val memberships = index.tradableMembers().filter { it.market == m && it.symbol == symbol }
        if (memberships.isEmpty()) return FollowUpFacts(request, FollowUpStatus.UNAVAILABLE)
        val (scope, peers) = peers(symbol, memberships.map { it.indexId })
        if (peers.isEmpty()) return FollowUpFacts(request, FollowUpStatus.UNAVAILABLE)
        val today = MarketSessions.tradingDateOf(m, now)
        val from = today.minusDays(SHORT_CALENDAR_DAYS)
        val bench = completed(m, market.benchmarkDailyBars(m, from, today, null), now)
        val benchReturn = return5(bench) ?: return FollowUpFacts(request, FollowUpStatus.UNAVAILABLE)
        val lastDay = bench.last().date

        fun excess(s: Symbol): Double? {
            val bars = completed(m, market.dailyBars(s, m, from, today), now)
            if (bars.lastOrNull()?.date != lastDay) return null
            return return5(bars)?.let { it - benchReturn }
        }
        val excesses = peers.mapNotNull { runCatching { excess(it) }.getOrNull() }
        if (excesses.size < MIN_PEERS) return FollowUpFacts(request, FollowUpStatus.UNAVAILABLE)
        return FollowUpFacts(
            request,
            FollowUpStatus.DONE,
            sector =
                SectorMoveFacts(
                    scope = scope,
                    peers = excesses.size,
                    peerMeanExcess5dPct = FollowUpFacts.round2(excesses.average() * 100.0),
                    symbolExcess5dPct = runCatching { excess(symbol) }.getOrNull()?.let { FollowUpFacts.round2(it * 100.0) },
                ),
        )
    }

    private fun peers(
        symbol: Symbol,
        indexIds: List<String>,
    ): Pair<SectorScope, List<Symbol>> {
        for (id in indexIds) {
            val set = runCatching { index.find(id.lowercase()) }.getOrNull() ?: continue
            val mine = set.items.firstOrNull { it.symbol == symbol } ?: continue
            val others = set.items.filter { it.symbol != symbol }.sortedByDescending { it.weight }
            val sameSector = if (mine.sector.isBlank()) emptyList() else others.filter { it.sector == mine.sector }
            if (sameSector.isNotEmpty()) return SectorScope.SECTOR to sameSector.take(PEERS).map { it.symbol }
            if (others.isNotEmpty()) return SectorScope.INDEX to others.take(PEERS).map { it.symbol }
        }
        val id = indexIds.first()
        val others =
            index
                .tradableMembers()
                .filter { it.indexId == id && it.symbol != symbol }
                .map { it.symbol }
                .distinct()
        return SectorScope.INDEX to others.take(PEERS)
    }

    /** 진행 중인 봉은 쓰지 않는다(의견 입력의 차트 숫자와 같은 규칙). */
    private fun completed(
        m: Market,
        bars: List<DailyBarView>,
        now: Instant,
    ): List<DailyBarView> {
        val today = MarketSessions.tradingDateOf(m, now)
        val closeAt = MarketSessions.regularSession(m, today).second.toInstant()
        return bars.sortedBy { it.date }.filter { it.date.isBefore(today) || (it.date == today && !now.isBefore(closeAt)) }
    }

    private fun return5(bars: List<DailyBarView>): Double? {
        if (bars.size < SHORT_BARS + 1) return null
        val last = bars.last().close.toDouble()
        val base = bars[bars.size - 1 - SHORT_BARS].close.toDouble()
        return if (last > 0.0 && base > 0.0) last / base - 1.0 else null
    }

    private fun pct(ratio: Double): Double = FollowUpFacts.round2((ratio - 1.0) * 100.0)

    companion object {
        /** 상태 화면은 이 앞머리가 붙은 버린 출력을 공시 판정 에이전트의 수에서 뺀다. */
        const val FOLLOW_UP_REF_PREFIX = "followup:"
        val DISCLOSURE_WINDOW: Duration = Duration.ofHours(72)
        private const val RECENT_LIMIT = 20
        private const val LONG_BARS = 60
        private const val SHORT_BARS = 5
        private const val SHORT_CALENDAR_DAYS = 20L
        const val PEERS = 10
        const val MIN_PEERS = 3
    }
}
