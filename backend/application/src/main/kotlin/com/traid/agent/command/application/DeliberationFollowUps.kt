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
 * 되묻기 (ADR-0022 2절). 검토가 요청한 것 가운데 허용 목록에 있는 것 하나를 코드가 실행한다. 검토 에이전트도 의견 에이전트도 외부를 부르지 않는다.
 * 결과는 숫자와 enum만 최종의 입력에 들어간다. 1단계(그림자)에서는 아무것도 저장하지 않는다(공시 판정도 메시지로 남기지 않는다). 가져오지 못하면 `unavailable`이고 최종은 그대로 부른다.
 * LLM은 `DISCLOSURE_CHECK`에서만 한 번 부르고, 등급은 그 협의의 등급이다.
 */
class DeliberationFollowUps(
    private val market: MarketQuery,
    private val clusters: EventClusterQuery,
    private val index: IndexConstituentQuery,
    private val messages: AgentMessageRepository,
    private val disclosures: AssessDisclosuresService,
    private val llmModelId: () -> String,
) {
    fun run(
        requests: List<FollowUpRequest>,
        symbol: Symbol,
        m: Market,
        now: Instant,
        work: AgentWork,
        /** 협의의 부른 묶음 ID. 되묻기 공시 판정의 버린 출력이 이 값으로 남는다. */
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

    /** 그 종목의 최근 72시간 공시 묶음 가운데 공시 판정이 없는 가장 최근 것 하나를 판정한다. */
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
                .filter { it.kind == ClusterKindView.DISCLOSURE && !it.firstBackfill }
        if (recent.isEmpty()) return FollowUpFacts(request, FollowUpStatus.NOTHING_FOUND)
        val assessed = messages.assessedArticles(recent.map { it.firstArticleId }, llmModelId(), AgentPrompts.DISCLOSURE.version)
        val target =
            recent
                .filter { it.firstArticleId !in assessed }
                .maxWithOrNull(compareBy({ it.firstPublishedAt }, { it.id }))
                ?: return FollowUpFacts(request, FollowUpStatus.NOTHING_FOUND)
        // 버린 출력은 되묻기 표시를 붙여 남긴다: 공시 판정 에이전트의 버린 출력 비율에 섞이지 않게 한다.
        val facts =
            disclosures.assessForFollowUp(target, work, FOLLOW_UP_REF_PREFIX + triggerRef)
                ?: return FollowUpFacts(request, FollowUpStatus.UNAVAILABLE)
        return FollowUpFacts(request, FollowUpStatus.DONE, disclosure = facts)
    }

    /** 60거래일 숫자: 수익률, 60일 이동평균과의 거리, 60일 고점·저점과의 거리. 완결된 일봉만 쓴다. */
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

    /**
     * 같은 지수 구성 종목들의 5거래일 초과수익 평균(ADR-0022 2절). 범위는 열어 둔 질문이라 처음에는 이렇게 둔다:
     * 같은 지수 안의 같은 업종에서 비중이 큰 종목 [PEERS]개, 업종을 모르거나 같은 업종이 없으면 그 지수에서 비중이 큰 [PEERS]개.
     * 벤치마크는 그 시장 지수(채점과 같은 기본값). [MIN_PEERS]개보다 적게 계산되면 `unavailable`이다.
     */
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
        // 비중을 모르는 지수(나스닥100): 구성 종목 순서대로.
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
        /** 되묻기로 부른 공시 판정의 버린 출력 `trigger_ref` 앞머리. 상태 화면은 이것을 공시 판정 에이전트의 수에서 뺀다. */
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
