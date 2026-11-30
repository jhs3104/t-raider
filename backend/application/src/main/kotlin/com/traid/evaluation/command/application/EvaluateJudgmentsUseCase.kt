package com.traid.evaluation.command.application

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Returns
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.evaluation.command.domain.entity.Outcome
import com.traid.evaluation.command.domain.repository.OutcomeRepository
import com.traid.evaluation.command.domain.service.HitRuleService
import com.traid.evaluation.command.domain.service.ReferenceRuleService
import com.traid.evaluation.command.domain.vo.Direction
import com.traid.evaluation.command.domain.vo.PriceBar
import com.traid.evaluation.command.domain.vo.Reference
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.market.query.DailyBarView
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.LocalDate

data class EvaluationReport(
    val saved: Int,
    val failed: Int,
)

class EvaluateJudgmentsUseCase(
    private val judgments: JudgmentQuery,
    private val market: MarketQuery,
    private val listed: ListedStockQuery,
    private val outcomes: OutcomeRepository,
    /** 이 기간 안의 판정만 평가한다 (traid.evaluation.lookback). */
    private val lookback: Duration,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 최근 lookback 안의 판정 중 5거래일 결과가 아직 없는 것을 (다시) 평가한다. 소급 판정은 건너뛴다. */
    fun evaluatePending(): EvaluationReport {
        val now = clock.instant()
        val candidates =
            judgments
                .all(now.minus(lookback), now.plusSeconds(1))
                .filter { !it.backfill }
        val existing = outcomes.findByJudgmentIds(candidates.map { it.id }).associateBy { it.judgmentId }
        val pending = candidates.filter { existing[it.id]?.hit5d == null }
        val series = SeriesCache(pending)
        var saved = 0
        var failed = 0
        for (j in pending) {
            try {
                val outcome = evaluate(j, series) ?: continue
                outcomes.save(outcome)
                saved++
            } catch (e: Exception) {
                failed++
                log.warn("Evaluation failed for judgment {}", j.id, e)
            }
        }
        return EvaluationReport(saved, failed)
    }

    /** 한 번 도는 동안 벤치마크(시장별)와 종목(시장·종목별) 일봉을 한 번씩만 받는다. 실패도 기억한다. */
    private inner class SeriesCache(
        pending: List<JudgmentView>,
    ) {
        private val benchFrom = mutableMapOf<Benchmark, LocalDate>()
        private val exchanges = listed.all().associate { (it.market to it.symbol) to it.exchange }
        private val stockFrom = mutableMapOf<Pair<Market, Symbol>, LocalDate>()
        private val cache = mutableMapOf<Any, Result<List<PriceBar>>>()

        init {
            for (j in pending) {
                val from = MarketSessions.tradingDateOf(j.targetMarket, j.publishedAt).minusDays(LOOKBEHIND_DAYS)
                benchFrom.merge(benchmarkOf(j.targetMarket, j.targetSymbol), from) { x, y -> minOf(x, y) }
                j.targetSymbol?.let { stockFrom.merge(j.targetMarket to it, from) { x, y -> minOf(x, y) } }
            }
        }

        /** 종목의 거래소가 벤치마크를 가른다(코스닥은 코스닥 지수). 시장 전체 판정(종목 없음)과 거래소를 모르는 종목은 시장 기본값이다. */
        fun benchmarkOf(
            m: Market,
            symbol: Symbol?,
        ) = Benchmark(m, symbol?.let { exchanges[m to it] }?.takeIf { it == Exchange.KOSDAQ })

        fun bench(b: Benchmark): List<PriceBar> =
            cache
                .getOrPut(b) {
                    runCatching {
                        val m = b.market
                        val today = MarketSessions.tradingDateOf(m, clock.instant())
                        settled(market.benchmarkDailyBars(m, benchFrom.getValue(b), today, b.exchange), m, today)
                    }
                }.getOrThrow()

        fun stock(
            m: Market,
            symbol: Symbol,
        ): List<PriceBar> =
            cache
                .getOrPut(m to symbol) {
                    runCatching {
                        val today = MarketSessions.tradingDateOf(m, clock.instant())
                        settled(market.dailyBars(symbol, m, stockFrom.getValue(m to symbol), today), m, today)
                    }
                }.getOrThrow()
    }

    private fun evaluate(
        j: JudgmentView,
        cache: SeriesCache,
    ): Outcome? {
        val m = j.targetMarket
        val symbol = j.targetSymbol
        val bench = cache.bench(cache.benchmarkOf(m, symbol))
        val series = if (symbol == null) bench else cache.stock(m, symbol)

        val found = ReferenceRuleService.reference(j.publishedAt, m, series) ?: return null
        // 시장 전체 판정은 일봉의 시가가 믿을 수 없어(FRED는 시가=종가) 기준일 전날 종가를 쓴다.
        val ref =
            if (symbol == null && found.kind == Reference.Kind.OPEN) {
                val prev = bench.filter { it.date.isBefore(found.day) }.maxByOrNull { it.date } ?: return null
                found.copy(price = prev.close)
            } else {
                found
            }
        val benchBase = if (symbol == null) null else benchmarkBase(bench, ref)
        val direction = Direction.valueOf(j.verdict.name)

        fun horizon(k: Int): Triple<BigDecimal?, BigDecimal?, Boolean?> {
            val date = ReferenceRuleService.horizonDate(series, ref.day, k) ?: return Triple(null, null, null)
            val ret = Returns.simple(ref.price, series.closeOn(date))
            val excess =
                when {
                    ret == null -> null
                    symbol == null -> ret
                    else -> Returns.simple(benchBase, bench.closeOn(date))?.let { ret.subtract(it) }
                }
            return Triple(ret, excess, excess?.let { HitRuleService.hit(direction, it) })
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
            actionable = ReferenceRuleService.actionable(j.judgedAt, m, found),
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

    /** 벤치마크 지수를 가르는 키. exchange가 null이면 시장 기본 지수다. */
    private data class Benchmark(
        val market: Market,
        val exchange: Exchange?,
    )

    private companion object {
        const val LOOKBEHIND_DAYS = 10L
    }
}
