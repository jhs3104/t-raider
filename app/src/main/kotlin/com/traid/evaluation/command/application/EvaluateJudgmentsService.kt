package com.traid.evaluation.command.application

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.zone
import com.traid.evaluation.command.domain.Direction
import com.traid.evaluation.command.domain.HitRule
import com.traid.evaluation.command.domain.Outcome
import com.traid.evaluation.command.domain.OutcomeRepository
import com.traid.evaluation.command.domain.PriceBar
import com.traid.evaluation.command.domain.Reference
import com.traid.evaluation.command.domain.ReferenceRule
import com.traid.evaluation.command.domain.Returns
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.market.query.DailyBarView
import com.traid.market.query.MarketQuery
import com.traid.support.config.TraidProperties
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate

data class EvaluationReport(
    val saved: Int,
    val failed: Int,
)

class EvaluateJudgmentsService(
    private val judgments: JudgmentQuery,
    private val market: MarketQuery,
    private val outcomes: OutcomeRepository,
    private val props: TraidProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 최근 lookback 안의 판정 중 5거래일 결과가 아직 없는 것을 (다시) 평가한다. 소급 판정은 건너뛴다. */
    fun evaluatePending(): EvaluationReport {
        val now = clock.instant()
        val candidates =
            judgments
                .all(now.minus(props.evaluation.lookback), now.plusSeconds(1))
                .filter { !it.backfill }
        val existing = outcomes.findByJudgmentIds(candidates.map { it.id }).associateBy { it.judgmentId }
        var saved = 0
        var failed = 0
        for (j in candidates) {
            if (existing[j.id]?.hit5d != null) continue
            try {
                val outcome = evaluate(j) ?: continue
                outcomes.save(outcome)
                saved++
            } catch (e: Exception) {
                failed++
                log.warn("Evaluation failed for judgment {}: {}", j.id, e.message)
            }
        }
        return EvaluationReport(saved, failed)
    }

    private fun evaluate(j: JudgmentView): Outcome? {
        val now = clock.instant()
        val m = j.targetMarket
        val today = MarketSessions.tradingDateOf(m, now)
        val from = MarketSessions.tradingDateOf(m, j.publishedAt).minusDays(LOOKBEHIND_DAYS)
        val bench = settled(market.benchmarkDailyBars(m, from, today), m, today)
        val symbol = j.targetSymbol
        val series = if (symbol == null) bench else settled(market.dailyBars(symbol, m, from, today), m, today)

        val ref = ReferenceRule.reference(j.publishedAt, m, series) ?: return null
        val benchBase = if (symbol == null) null else benchmarkBase(bench, ref)
        val direction = Direction.valueOf(j.verdict.name)

        fun horizon(k: Int): Triple<BigDecimal?, BigDecimal?, Boolean?> {
            val date = ReferenceRule.horizonDate(series, ref.day, k) ?: return Triple(null, null, null)
            val ret = Returns.simpleOrNull(ref.price, series.closeOn(date))
            val excess =
                when {
                    ret == null -> null
                    symbol == null -> ret
                    else -> Returns.simpleOrNull(benchBase, bench.closeOn(date))?.let { ret.subtract(it) }
                }
            return Triple(ret, excess, excess?.let { HitRule.hit(direction, it) })
        }

        val (ret1, excess1, hit1) = horizon(1)
        val (ret5, excess5, hit5) = horizon(5)
        return Outcome(
            judgmentId = j.id,
            modelId = j.modelId,
            market = m,
            probability = j.probability,
            withheld = j.withheld,
            late = j.late,
            referenceDay = ref.day,
            referencePrice = ref.price,
            return1d = ret1,
            return5d = ret5,
            excess1d = excess1,
            excess5d = excess5,
            hit1d = hit1,
            hit5d = hit5,
            evaluatedAt = clock.instant(),
        )
    }

    /** 시가 기준이면 기준일 전날 종가, 종가 기준이면 기준일 종가. */
    private fun benchmarkBase(
        bench: List<PriceBar>,
        ref: Reference,
    ): BigDecimal? =
        when (ref.kind) {
            Reference.Kind.OPEN -> bench.filter { it.date.isBefore(ref.day) }.maxByOrNull { it.date }?.close
            Reference.Kind.CLOSE -> bench.closeOn(ref.day)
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
        return bars
            .filter { !(open && it.date == today) }
            .map { PriceBar(it.date, it.open, it.close) }
    }

    private companion object {
        const val LOOKBEHIND_DAYS = 10L
    }
}
