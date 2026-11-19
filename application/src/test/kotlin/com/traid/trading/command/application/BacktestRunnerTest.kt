package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.IndicatorReading
import com.traid.trading.command.domain.JudgmentInput
import com.traid.trading.command.domain.RuleSet
import com.traid.trading.command.domain.TradingLimits
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BacktestRunnerTest {
    private val samsung = Symbol("005930")
    private val clock = Clock.fixed(Instant.parse("2026-11-20T00:00:00Z"), ZoneOffset.UTC)

    private class Mem : BacktestResultStore {
        var saved: BacktestRecord? = null

        override fun save(record: BacktestRecord) {
            saved = record
        }

        override fun latest() = saved
    }

    private class History(
        var calls: Int = 0,
    ) : StoredJudgmentHistory {
        override fun judgments(
            from: Instant,
            to: Instant,
        ): List<JudgmentInput> {
            calls++
            return emptyList()
        }

        override fun nasdaqReadings(
            from: Instant,
            to: Instant,
        ): List<IndicatorReading> = emptyList()
    }

    /** 20일 이상 완만히 오르는 일봉. 평일만. */
    private fun bars(
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar> =
        generateSequence(from) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .filter { it.dayOfWeek.value in 1..5 }
            .mapIndexed {
                i,
                d,
                ->
                DailyBar(d, bd("100").add(bd(i.toString()).multiply(bd("0.2"))), bd("100").add(bd(i.toString()).multiply(bd("0.2"))))
            }.toList()

    private fun runner(
        store: Mem = Mem(),
        history: History = History(),
        watch: List<Instrument> = listOf(Instrument(samsung, Market.KR, "삼성전자")),
    ) = BacktestRunner(
        RuleSet(version = "bt", primaryModel = "jev", staleness = Duration.ofHours(12)),
        TradingLimits(),
        { watch },
        { _, _, from, to -> bars(from, to) },
        history,
        store,
        { bd("1400") },
        clock,
    )

    @Test
    fun priceOnlyRunsWithoutReadingJudgmentsAndIsFlaggedInTheStoredRecord() {
        val store = Mem()
        val history = History()
        val record = runner(store, history).run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = true)
        assertTrue(record.priceOnly)
        assertEquals(0, history.calls)
        assertTrue(store.saved!!.priceOnly)
        assertTrue(record.result.tradeCount + record.result.openPositions.size >= 1, "a rising series must enter on price alone")
        assertTrue(record.result.optimistic)
    }

    @Test
    fun theJudgmentVariantReadsStoredJudgmentsAndIsNotPriceOnly() {
        val history = History()
        val record = runner(history = history).run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = false)
        assertEquals(false, record.priceOnly)
        assertEquals(1, history.calls)
        assertEquals(0, record.result.tradeCount) // 판정이 없으면 진입하지 않는다
    }

    @Test
    fun theRangeAndTheWatchlistAreBounded() {
        assertFailsWith<BacktestRequestInvalid> { runner().run(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 10, 1), false) }
        assertFailsWith<BacktestRequestInvalid> { runner().run(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 1), false) }
        assertFailsWith<BacktestRequestInvalid> {
            runner(
                watch = emptyList(),
            ).run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1), false)
        }
        val many = (1..31).map { Instrument(Symbol("%06d".format(it)), Market.KR, "x$it") }
        assertFailsWith<BacktestRequestInvalid> { runner(watch = many).run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1), false) }
    }

    @Test
    fun onlyOneBacktestRunsAtATimeAndASlowOneTimesOut() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val slow = BacktestService({ error("never") }, Duration.ofMillis(200))
        val blocking =
            BacktestService(
                {
                    gate.await()
                    runner()
                },
                Duration.ofMillis(200),
            )
        assertFailsWith<BacktestTimedOut> { blocking.run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1), false) }
        gate.countDown()
        assertFailsWith<IllegalStateException> { slow.run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1), false) }
    }
}
