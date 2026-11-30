package com.traid.evaluation.command.application

import com.traid.agent.query.AgentKindView
import com.traid.agent.query.AgentScoringItemView
import com.traid.agent.query.AgentScoringQuery
import com.traid.agent.query.DeliberationStepView
import com.traid.agent.query.ImpactView
import com.traid.agent.query.MoodStateView
import com.traid.agent.query.OpinionActionView
import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Returns
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.evaluation.command.domain.entity.AgentOutcome
import com.traid.evaluation.command.domain.repository.AgentOutcomeRepository
import com.traid.evaluation.command.domain.service.HitRuleService
import com.traid.evaluation.command.domain.service.MoodHitRuleService
import com.traid.evaluation.command.domain.service.ReferenceRuleService
import com.traid.evaluation.command.domain.vo.Direction
import com.traid.evaluation.command.domain.vo.PriceBar
import com.traid.evaluation.command.domain.vo.Reference
import com.traid.evaluation.command.domain.vo.ScoredAgent
import com.traid.evaluation.command.domain.vo.ScoredMood
import com.traid.evaluation.command.domain.vo.ScoredVariant
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class AgentEvaluationReport(
    val messages: Int,
    val saved: Int,
    val failed: Int,
)

/**
 * 에이전트 메시지 채점 (ADR-0021 9절). agent의 표나 command를 읽지 않고 [AgentScoringQuery]로만 읽는다.
 * 공시 판정: 기사 발행 시각 기준(ADR-0009), 1·5거래일 초과수익(거래소 벤치마크, ADR-0013), [HitRuleService].
 * 매매 의견: 의견 저장 시각을 발행 시각 자리에 넣는다, 1·5거래일 초과수익, [HitRuleService] 같은 뜻(buy > 0, sell < 0, hold ±1%).
 * 시장 분위기: 그 매매일 하루, 국내는 코스피 시가 → 종가, 미국은 나스닥 전날 종가 → 그날 종가, [MoodHitRuleService]. 합친 상태·숫자만·LLM만을 따로.
 * 채점은 (메시지, 변형, 지평)마다 한 번만 넣고 고치지 않는다. 해당 일봉이 아직 없으면 넣지 않고 다음 실행을 기다린다.
 */
class EvaluateAgentMessagesService(
    private val scoring: AgentScoringQuery,
    private val market: MarketQuery,
    private val listed: ListedStockQuery,
    private val outcomes: AgentOutcomeRepository,
    /** 이 기간 안에 저장된 메시지만 본다. */
    private val lookback: Duration,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(EvaluateAgentMessagesService::class.java)

    fun evaluatePending(): AgentEvaluationReport {
        val now = clock.instant()
        val items = mutableListOf<AgentScoringItemView>()
        var cursorAt: Instant? = now.minus(lookback)
        var cursorId: UUID? = UUID(0, 0)
        while (true) {
            val page = scoring.after(cursorAt, cursorId, PAGE)
            items += page
            if (page.size < PAGE) break
            cursorAt = page.last().createdAt
            cursorId = page.last().messageId
        }
        if (items.isEmpty()) return AgentEvaluationReport(0, 0, 0)
        val done = outcomes.scoredKeys(items.map { it.messageId })
        val bars = Bars(now)
        var saved = 0
        var failed = 0
        for (item in items) {
            val wanted = wanted(item).filter { Triple(item.messageId, it.first, it.second) !in done }
            if (wanted.isEmpty()) continue
            try {
                for (o in score(item, wanted, bars, now)) if (outcomes.insert(o)) saved++
            } catch (e: Exception) {
                failed++
                log.warn("agent evaluation failed for message {}: {}", item.messageId, e.javaClass.simpleName)
            }
        }
        return AgentEvaluationReport(items.size, saved, failed)
    }

    /** 채점할 (변형, 지평). 협의의 초안은 `draft`로 같은 방법으로 재고, 검토는 방향이 없어 재지 않는다(ADR-0022 4절). */
    private fun wanted(item: AgentScoringItemView): List<Pair<ScoredVariant, Int>> =
        when (item.agent) {
            AgentKindView.DISCLOSURE -> listOf(ScoredVariant.MAIN to 1, ScoredVariant.MAIN to 5)
            AgentKindView.TRADE_OPINION ->
                if (item.step == DeliberationStepView.DRAFT) {
                    listOf(ScoredVariant.DRAFT to 1, ScoredVariant.DRAFT to 5)
                } else {
                    listOf(ScoredVariant.MAIN to 1, ScoredVariant.MAIN to 5)
                }
            AgentKindView.OPINION_REVIEW -> emptyList()
            AgentKindView.MARKET_MOOD ->
                listOfNotNull(
                    ScoredVariant.COMBINED to 1,
                    ScoredVariant.NUMERIC to 1,
                    if (item.llmState != null) ScoredVariant.LLM to 1 else null,
                )
        }

    private fun score(
        item: AgentScoringItemView,
        wanted: List<Pair<ScoredVariant, Int>>,
        bars: Bars,
        now: Instant,
    ): List<AgentOutcome> =
        when (item.agent) {
            AgentKindView.MARKET_MOOD -> scoreMood(item, wanted, bars, now)
            AgentKindView.DISCLOSURE -> {
                val impact = item.disclosureImpact ?: return emptyList()
                val at = item.publishedAt ?: return emptyList()
                scoreStock(item, wanted, bars, at, direction(impact), item.label, now)
            }
            AgentKindView.TRADE_OPINION -> {
                val action = item.opinionAction ?: return emptyList()
                scoreStock(item, wanted, bars, item.createdAt, direction(action), item.label, now)
            }
            AgentKindView.OPINION_REVIEW -> emptyList()
        }

    private fun direction(i: ImpactView) =
        when (i) {
            ImpactView.POSITIVE -> Direction.POSITIVE
            ImpactView.NEGATIVE -> Direction.NEGATIVE
            ImpactView.NEUTRAL -> Direction.NEUTRAL
        }

    private fun direction(a: OpinionActionView) =
        when (a) {
            OpinionActionView.BUY -> Direction.POSITIVE
            OpinionActionView.SELL -> Direction.NEGATIVE
            OpinionActionView.HOLD -> Direction.NEUTRAL
        }

    /** 종목 메시지(공시 판정, 의견): ADR-0009 기준일·기준 가격, 거래소 벤치마크 초과수익. */
    private fun scoreStock(
        item: AgentScoringItemView,
        wanted: List<Pair<ScoredVariant, Int>>,
        bars: Bars,
        referenceAt: Instant,
        direction: Direction,
        label: String,
        now: Instant,
    ): List<AgentOutcome> {
        val m = item.market
        val symbol = item.symbol ?: return emptyList()
        val series = bars.stock(m, symbol)
        val bench = bars.bench(m, bars.exchangeOf(m, symbol))
        val ref = ReferenceRuleService.reference(referenceAt, m, series) ?: return emptyList()
        val benchBase =
            when (ref.kind) {
                Reference.Kind.OPEN -> bench.filter { it.date.isBefore(ref.day) }.maxByOrNull { it.date }?.close
                Reference.Kind.CLOSE -> bench.closeOn(ref.day)
            }
        val actionable = ReferenceRuleService.actionable(item.createdAt, m, ref)
        return wanted.mapNotNull { (variant, k) ->
            val end = ReferenceRuleService.horizonDate(series, ref.day, k) ?: return@mapNotNull null
            val ret = Returns.simple(ref.price, series.closeOn(end))
            val benchRet = Returns.simple(benchBase, bench.closeOn(end))
            val excess = if (ret != null && benchRet != null) ret.subtract(benchRet) else null
            AgentOutcome(
                messageId = item.messageId,
                variant = variant,
                horizonDays = k,
                agent = if (item.agent == AgentKindView.DISCLOSURE) ScoredAgent.DISCLOSURE else ScoredAgent.TRADE_OPINION,
                modelId = item.modelId,
                promptVersion = item.promptVersion,
                market = m,
                symbol = symbol.value,
                label = label,
                probability = item.probability,
                withheld = item.withheld,
                late = item.late,
                referenceDay = ref.day,
                referencePrice = ref.price,
                endDay = end,
                returnValue = ret,
                benchmarkReturn = benchRet,
                excess = excess,
                hit = excess?.let { HitRuleService.hit(direction, it) },
                actionable = actionable,
                evaluatedAt = now,
            )
        }
    }

    /** 분위기: 그 매매일 하루의 지수 방향. 국내는 코스피 시가 → 종가, 미국은 나스닥 전날 종가 → 그날 종가(FRED 시가는 믿을 수 없다). */
    private fun scoreMood(
        item: AgentScoringItemView,
        wanted: List<Pair<ScoredVariant, Int>>,
        bars: Bars,
        now: Instant,
    ): List<AgentOutcome> {
        val m = item.market
        val day = item.sessionDate ?: return emptyList()
        val index = bars.bench(m, null)
        val bar = index.firstOrNull { it.date == day } ?: return emptyList()
        val base =
            when (m) {
                Market.KR -> bar.open
                Market.US -> index.filter { it.date.isBefore(day) }.maxByOrNull { it.date }?.close ?: return emptyList()
            }
        val ret = Returns.simple(base, bar.close) ?: return emptyList()
        return wanted.mapNotNull { (variant, _) ->
            val state =
                when (variant) {
                    ScoredVariant.COMBINED -> item.moodState
                    ScoredVariant.NUMERIC -> item.numericState
                    ScoredVariant.LLM -> item.llmState
                    ScoredVariant.MAIN, ScoredVariant.DRAFT -> null
                } ?: return@mapNotNull null
            val mood = mood(state)
            AgentOutcome(
                messageId = item.messageId,
                variant = variant,
                horizonDays = 1,
                agent = ScoredAgent.MARKET_MOOD,
                modelId = item.modelId,
                promptVersion = item.promptVersion,
                market = m,
                symbol = "",
                label = mood.wire,
                probability = item.probability,
                // 판단 보류와 unknown은 채점하되 적중률에서 뺀다. 숫자만·LLM만은 그 상태가 unknown일 때만 보류다.
                withheld = if (variant == ScoredVariant.COMBINED) item.withheld else mood == ScoredMood.UNKNOWN,
                late = item.late,
                referenceDay = day,
                referencePrice = base,
                endDay = day,
                returnValue = ret,
                benchmarkReturn = null,
                excess = ret,
                hit = MoodHitRuleService.hit(mood, ret),
                actionable = !item.late,
                evaluatedAt = now,
            )
        }
    }

    private fun mood(s: MoodStateView) =
        when (s) {
            MoodStateView.RISK_ON -> ScoredMood.RISK_ON
            MoodStateView.NEUTRAL -> ScoredMood.NEUTRAL
            MoodStateView.RISK_OFF -> ScoredMood.RISK_OFF
            MoodStateView.UNKNOWN -> ScoredMood.UNKNOWN
        }

    private fun List<PriceBar>.closeOn(date: LocalDate): BigDecimal? = firstOrNull { it.date == date }?.close

    /** 한 번 도는 동안 일봉을 종목·벤치마크마다 한 번씩만 받는다. 오늘 장이 끝나지 않았으면 오늘 봉은 확정 전이라 뺀다. */
    private inner class Bars(
        private val now: Instant,
    ) {
        private val cache = HashMap<Any, List<PriceBar>>()
        private val exchanges: Map<Pair<Market, Symbol>, Exchange?> by lazy {
            runCatching { listed.all().associate { (it.market to it.symbol) to it.exchange } }.getOrDefault(emptyMap())
        }

        fun exchangeOf(
            m: Market,
            symbol: Symbol,
        ): Exchange? = exchanges[m to symbol]?.takeIf { it == Exchange.KOSDAQ }

        /** 한 실행에서 받는 일봉의 시작: 거슬러 보는 기간의 첫날에서 열흘 앞. 메시지마다 다시 받지 않는다. */
        private fun from(m: Market): LocalDate = MarketSessions.tradingDateOf(m, now.minus(lookback)).minusDays(LOOKBEHIND_DAYS)

        fun stock(
            m: Market,
            symbol: Symbol,
        ): List<PriceBar> =
            cache.getOrPut(m to symbol) {
                val today = MarketSessions.tradingDateOf(m, now)
                settled(market.dailyBars(symbol, m, from(m), today).map { PriceBar(it.date, it.open, it.close) }, m, today)
            }

        fun bench(
            m: Market,
            exchange: Exchange?,
        ): List<PriceBar> =
            cache.getOrPut(Triple("bench", m, exchange)) {
                val today = MarketSessions.tradingDateOf(m, now)
                settled(market.benchmarkDailyBars(m, from(m), today, exchange).map { PriceBar(it.date, it.open, it.close) }, m, today)
            }

        private fun settled(
            bars: List<PriceBar>,
            m: Market,
            today: LocalDate,
        ): List<PriceBar> {
            val closeAt = MarketSessions.regularSession(m, today).second
            val open = now.atZone(m.zone()).isBefore(closeAt)
            return bars.filter { !(open && it.date == today) }
        }
    }

    private companion object {
        const val PAGE = 500
        const val LOOKBEHIND_DAYS = 10L
    }
}
