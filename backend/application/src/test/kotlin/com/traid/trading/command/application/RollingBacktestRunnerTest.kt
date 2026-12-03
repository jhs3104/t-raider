package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.RollingBacktestSummary
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 일봉은 손으로 만든 합성 데이터이고 규칙의 수익성에 대한 증거가 아니다. */
class RollingBacktestRunnerTest {
    private fun bd(v: Int) = BigDecimal(v)

    private val to = LocalDate.of(2026, 11, 20)
    private val from = to.minusDays(200)
    private val clock: Clock = Clock.fixed(Instant.parse("2026-11-21T00:00:00Z"), ZoneOffset.UTC)
    private val dates: List<LocalDate> =
        generateSequence(from.minusDays(160)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .filter { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
            .toList()

    /** 오르내리는 톱니 모양이라 가격만 쓴 판정 경로가 여러 번 사고판다. */
    private fun saw(
        base: Int,
        period: Int,
        shift: Int,
    ): List<DailyBar> {
        val closes = dates.indices.map { i -> base + 40 * (((i + shift) % period) - period / 2) + i }
        return closes.mapIndexed { i, close ->
            val open = if (i == 0) close else closes[i - 1]
            DailyBar(dates[i], bd(open), bd(close), bd(maxOf(open, close) + 30), bd(minOf(open, close) - 30), bd(1000))
        }
    }

    private val symbols = (1..4).map { Symbol("%06d".format(it)) }
    private val data: Map<Symbol, List<DailyBar>> =
        symbols.mapIndexed { i, s -> s to saw(10_000 + 1_000 * i, 9 + 2 * i, 3 * i) }.toMap()
    private val asked = mutableListOf<Symbol>()

    private val members =
        IndexMembership(
            listOf(
                IndexMemberSet(
                    "KOSPI200",
                    Market.KR,
                    clock.instant().minus(Duration.ofDays(1)),
                    null,
                    symbols.mapIndexed { i, s -> IndexMember("KOSPI200", Market.KR, s, "kr${s.value}", 30.0 - i) },
                ),
            ),
        )

    private val noHistory =
        object : StoredJudgmentHistory {
            override fun judgments(
                from: Instant,
                to: Instant,
            ): List<JudgmentInput> = emptyList()

            override fun nasdaqReadings(
                from: Instant,
                to: Instant,
            ): List<IndicatorReading> = emptyList()
        }

    private class NoStore : BacktestResultStore {
        override fun save(record: BacktestRecord) {}

        override fun latest(): BacktestRecord? = null
    }

    private class MemoryRolling : RollingBacktestStore {
        var last: RollingBacktestRecord? = null

        override fun save(record: RollingBacktestRecord) {
            last = record
        }

        override fun latest(): RollingBacktestRecord? = last
    }

    private val limits = TradingLimits(maxHoldings = 2)

    private val indexAsked = mutableListOf<Market>()

    private fun backtests(
        index: Map<Market, List<DailyBar>>? = null,
        indexFails: Boolean = false,
    ) = BacktestRunner(
        RuleSet(version = "fixture", primaryModel = "jev", scope = TradingScope.INDEX_MEMBERS),
        limits,
        { emptyList() },
        { symbol, _, f, t ->
            asked += symbol
            data.getValue(symbol).filter { !it.date.isBefore(f) && !it.date.isAfter(t) }
        },
        noHistory,
        NoStore(),
        { BigDecimal("1400") },
        clock,
        { members },
        { market, f, t ->
            indexAsked += market
            check(!indexFails) { "index down" }
            index?.get(market).orEmpty().filter { !it.date.isBefore(f) && !it.date.isAfter(t) }
        },
    )

    @Test
    fun windowsOf120DaysStartEveryFiveTradingDaysAndShareOneFetch() {
        val store = MemoryRolling()
        val record = RollingBacktestRunner(backtests(), store, clock).run(from, to)
        assertEquals(record, store.last)
        assertEquals(symbols, asked, "one request per symbol for every window and both gate settings")
        assertEquals(listOf(Market.KR), indexAsked, "one index request per market")
        assertEquals(listOf(false, true), record.runs.map { it.marketTrendGate })
        val tradingDays = dates.filter { !it.isBefore(from) && !it.isAfter(to) }
        val expectedStarts = tradingDays.filterIndexed { i, _ -> i % 5 == 0 }.filter { !it.plusDays(119).isAfter(to) }
        for (run in record.runs) {
            assertEquals(expectedStarts, run.windows.map { it.from })
            assertTrue(run.windows.size >= 10)
            assertTrue(run.windows.all { it.to == it.from.plusDays(119) })
            assertEquals(RollingBacktestSummary.of(run.windows, limits.dailyLossKrw), run.summary)
        }
        assertEquals(listOf("entry.judgment_sma"), record.entryPaths)
        assertEquals(120, record.windowDays)
        assertEquals(5, record.stepTradingDays)
    }

    @Test
    fun eachWindowIsTheSameRunAsAPlainBacktestOverThoseDates() {
        val record =
            RollingBacktestRunner(backtests(), MemoryRolling(), clock)
                .run(from, to, entryPaths = listOf("entry.judgment_sma"), marketTrendGate = false)
        assertEquals(emptyList(), indexAsked, "no index bars without the gate")
        val windows = record.runs.single().windows
        assertTrue(windows.sumOf { it.tradeCount } > 0, "the fixture trades")
        for (w in listOf(windows.first(), windows[windows.size / 2], windows.last())) {
            val plain = backtests().run(w.from, w.to, priceOnly = true, entryPaths = listOf("entry.judgment_sma")).result
            assertEquals(plain.tradeCount, w.tradeCount, "window ${w.from}")
            assertEquals(0, plain.netPnlKrw.compareTo(w.netPnlKrw))
            assertEquals(0, plain.maxDrawdownKrw.compareTo(w.maxDrawdownKrw))
            assertEquals(plain.winRate, w.winRate)
        }
        assertEquals(listOf("entry.judgment_sma"), record.entryPaths)
        assertEquals(mapOf("entry.judgment_sma" to ExitPolicy.FIXED), record.exitByPath)
    }

    private fun index(step: Int): List<DailyBar> =
        dates.indices.map { i ->
            val close = bd(2_500 + step * i)
            DailyBar(dates[i], close, close)
        }

    @Test
    fun withTheMarketTrendGateEntriesFollowTheIndexAndMissingIndexBarsMeanNoBuys() {
        val rising = RollingBacktestRunner(backtests(mapOf(Market.KR to index(+1))), MemoryRolling(), clock).run(from, to)
        val (off, on) = rising.runs
        assertTrue(off.windows.sumOf { it.tradeCount } > 0)
        assertEquals(off.windows, on.windows, "an index always above its 60-day average blocks nothing")
        assertTrue(rising.indexBars.getValue(Market.KR) > 60)

        val falling = RollingBacktestRunner(backtests(mapOf(Market.KR to index(-1))), MemoryRolling(), clock).run(from, to)
        assertTrue(falling.runs[1].windows.all { it.tradeCount == 0 }, "an index below its average blocks every new buy")
        assertEquals(off.windows, falling.runs[0].windows, "the run without the gate does not read the index")

        val missing = RollingBacktestRunner(backtests(), MemoryRolling(), clock).run(from, to, marketTrendGate = true)
        assertEquals(listOf(true), missing.runs.map { it.marketTrendGate })
        assertTrue(
            missing.runs
                .single()
                .windows
                .all { it.tradeCount == 0 },
            "no index bars, no buys",
        )
        assertEquals(mapOf(Market.KR to 0), missing.indexBars)
        assertEquals(emptyMap(), missing.indexErrors)

        val failing = RollingBacktestRunner(backtests(indexFails = true), MemoryRolling(), clock).run(from, to)
        assertEquals(mapOf(Market.KR to "IllegalStateException"), failing.indexErrors)
        assertEquals(mapOf(Market.KR to 0), failing.indexBars)
        assertTrue(failing.runs[1].windows.all { it.tradeCount == 0 }, "an index that cannot be read blocks every new buy")
        assertEquals(off.windows, failing.runs[0].windows)
    }

    @Test
    fun aRangeShorterThanOneWindowOrLongerThanTheLimitIsRefused() {
        assertFailsWith<BacktestRequestInvalid> { RollingBacktestRunner(backtests(), MemoryRolling(), clock).run(to.minusDays(100), to) }
        assertFailsWith<BacktestRequestInvalid> { RollingBacktestRunner(backtests(), MemoryRolling(), clock).run(to.minusYears(4), to) }
        assertFailsWith<BacktestRequestInvalid> {
            RollingBacktestRunner(backtests(), MemoryRolling(), clock).run(from, to, entryPaths = listOf("entry.nope"))
        }
        assertEquals(emptyList(), asked)
    }

    @Test
    fun theBacktestAndBothMeasurementsShareOneSlot() {
        val executor = BacktestExecutor()
        val gate = CountDownLatch(1)
        val started = CountDownLatch(1)
        val blocking =
            ScoreChartSignalsUseCase(
                {
                    started.countDown()
                    gate.await()
                    error("stopped")
                },
                Duration.ofSeconds(5),
                executor,
            )
        val pool = Executors.newSingleThreadExecutor()
        val first = pool.submit { runCatching { blocking.run(null, null) } }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        assertFailsWith<BacktestBusy> { RollingBacktestUseCase({ error("never") }, Duration.ofSeconds(5), executor).run(null, null) }
        assertFailsWith<BacktestBusy> { BacktestUseCase({ error("never") }, Duration.ofSeconds(5), executor).run(from, to, true) }
        gate.countDown()
        first.get(5, TimeUnit.SECONDS)
        pool.shutdown()
        assertEquals(
            30L,
            ScoreChartSignalsUseCase.DEFAULT_TIMEOUT.toMinutes(),
        )
        assertEquals(ScoreChartSignalsUseCase.DEFAULT_TIMEOUT, RollingBacktestUseCase.DEFAULT_TIMEOUT)
    }
}
