package com.traid.evaluation.command.application

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Returns
import com.traid.common.zone
import com.traid.evaluation.command.domain.entity.ChartOutcome
import com.traid.evaluation.command.domain.repository.ChartOutcomeRepository
import com.traid.evaluation.command.domain.service.ChartHitRuleService
import com.traid.evaluation.command.domain.service.ReferenceRuleService
import com.traid.evaluation.command.domain.vo.ChartCall
import com.traid.evaluation.command.domain.vo.PriceBar
import com.traid.judgment.query.ChartJudgmentQuery
import com.traid.judgment.query.ChartJudgmentView
import com.traid.market.query.DailyBarView
import com.traid.market.query.MarketQuery
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.LocalDate

/**
 * 차트 판정을 기준 봉 종가에서 5번째 거래일 종가까지의 초과수익(종목 수익률 - 거래소 벤치마크 수익률)으로 채점한다 (ADR 0014).
 * 5번째 봉이 아직 확정되지 않았으면 기다린다. 판단 보류도 채점해 두고 통계에서만 적중률에서 뺀다.
 */
class EvaluateChartJudgmentsService(
    private val judgments: ChartJudgmentQuery,
    private val market: MarketQuery,
    private val outcomes: ChartOutcomeRepository,
    private val lookback: Duration,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun evaluatePending(): EvaluationReport {
        val now = clock.instant()
        val all = judgments.since(now.minus(lookback))
        val done = outcomes.evaluatedIds(all.map { it.id })
        var saved = 0
        var failed = 0
        for (j in all.filter { it.id !in done }) {
            try {
                val outcome = evaluate(j) ?: continue
                outcomes.save(outcome)
                saved++
            } catch (e: Exception) {
                failed++
                log.warn("Chart evaluation failed for judgment {}", j.id, e)
            }
        }
        return EvaluationReport(saved, failed)
    }

    private fun evaluate(j: ChartJudgmentView): ChartOutcome? {
        val m = j.market
        val today = MarketSessions.tradingDateOf(m, clock.instant())
        val from = j.asOfBar.minusDays(2)
        val to = today
        val stock = settled(market.dailyBars(j.symbol, m, from, to), m, today)
        val end = ReferenceRuleService.horizonDate(stock, j.asOfBar, ChartHitRuleService.HORIZON) ?: return null
        val exchange = j.exchange?.let { runCatching { Exchange.valueOf(it) }.getOrNull() }
        val bench = settled(market.benchmarkDailyBars(m, from, to, exchange), m, today)
        val ret = Returns.simple(stock.closeOn(j.asOfBar), stock.closeOn(end)) ?: return null
        val benchRet = Returns.simple(bench.closeOn(j.asOfBar), bench.closeOn(end)) ?: return null
        val excess = ret.subtract(benchRet)
        return ChartOutcome(
            judgmentId = j.id,
            modelId = j.modelId,
            market = m,
            probability = j.probability,
            withheld = j.withheld,
            asOfBar = j.asOfBar,
            endBar = end,
            return5d = ret,
            benchmarkReturn5d = benchRet,
            excess5d = excess,
            hit = ChartHitRuleService.hit(ChartCall.valueOf(j.direction), excess),
            evaluatedAt = clock.instant(),
        )
    }

    private fun List<PriceBar>.closeOn(date: LocalDate): BigDecimal? = firstOrNull { it.date == date }?.close

    /** 오늘 장이 아직 끝나지 않았으면 오늘 봉은 확정 전이라 뺀다. */
    private fun settled(
        bars: List<DailyBarView>,
        m: Market,
        today: LocalDate,
    ): List<PriceBar> {
        val closeAt = MarketSessions.regularSession(m, today).second
        val open = clock.instant().atZone(m.zone()).isBefore(closeAt)
        return bars.filter { !(open && it.date == today) }.map { PriceBar(it.date, it.open, it.close) }
    }
}
