package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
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
    private val requested = mutableListOf<Symbol>()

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
        history: History? = History(),
        watch: List<Instrument> = listOf(Instrument(samsung, Market.KR, "삼성전자")),
        scope: TradingScope = TradingScope.WATCHLIST,
        members: IndexMembership = IndexMembership.EMPTY,
        stored: StoredJudgmentHistory? = null,
        selection: SelectionOptions = SelectionOptions(),
    ) = BacktestRunner(
        RuleSet(version = "bt", primaryModel = "jev", staleness = Duration.ofHours(12), scope = scope, selection = selection),
        TradingLimits(),
        { watch },
        { sym, _, from, to ->
            requested += sym
            bars(from, to)
        },
        stored ?: history!!,
        store,
        { bd("1400") },
        clock,
        { members },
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
        val slow = BacktestUseCase({ error("never") }, Duration.ofMillis(200))
        val blocking =
            BacktestUseCase(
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

    private fun members(
        count: Int,
        refreshedAt: Instant = Instant.parse("2026-11-18T00:00:00Z"),
    ) = IndexMembership(
        listOf(
            IndexMemberSet(
                "KOSPI200",
                Market.KR,
                refreshedAt,
                null,
                // 비중은 번호가 클수록 크다.
                (1..count).map { IndexMember("KOSPI200", Market.KR, Symbol("%06d".format(it)), "n$it", it.toDouble()) },
            ),
        ),
    )

    @Test
    fun priceOnlyWithIndexMembersTestsTheLargestMembersByWeightAndStaysWithinThirty() {
        val record =
            runner(scope = TradingScope.INDEX_MEMBERS, members = members(45), watch = emptyList())
                .run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = true)
        assertTrue(record.priceOnly)
        assertEquals(30, requested.size)
        assertEquals(setOf("000045", "000016"), setOf(requested.first().value, requested.last().value))
        assertTrue(requested.all { it.value.toInt() > 15 }, "the 30 largest of 45")
        assertTrue(record.result.tradeCount + record.result.openPositions.size >= 1, "a rising series enters on price alone")
        assertTrue(record.result.openPositions.all { it.symbol.value.toInt() > 15 })
    }

    @Test
    fun indexMemberSelectionTakesUpToOneHundredPerMarketButAnExplicitListStaysAtThirty() {
        val kr =
            IndexMemberSet(
                "KOSPI200",
                Market.KR,
                Instant.parse("2026-11-18T00:00:00Z"),
                null,
                (1..130).map {
                    IndexMember("KOSPI200", Market.KR, Symbol("%06d".format(it)), "k$it", it.toDouble())
                },
            )
        val us =
            IndexMemberSet(
                "SP500",
                Market.US,
                Instant.parse("2026-11-18T00:00:00Z"),
                null,
                (1..130).map {
                    IndexMember("SP500", Market.US, Symbol("US%03d".format(it)), "u$it", it.toDouble())
                },
            )
        val wide = SelectionOptions(backtestMembers = 200)
        val run =
            runner(scope = TradingScope.INDEX_MEMBERS, members = IndexMembership(listOf(kr, us)), watch = emptyList(), selection = wide)
        run.run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = true)
        assertEquals(200, requested.size)
        assertEquals(100, requested.count { it.value.startsWith("US") })
        assertEquals(100, requested.count { !it.value.startsWith("US") })
        assertEquals(200, requested.toSet().size)

        // 종목을 직접 적으면 31개부터 거절한다(구성 종목 범위에서도 마찬가지).
        requested.clear()
        val thirtyOne = (1..31).map { "%06d".format(it) }
        assertFailsWith<BacktestRequestInvalid> {
            run.run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = true, symbols = thirtyOne)
        }
        assertEquals(emptyList(), requested, "rejected before any candle request")
        run.run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = true, symbols = thirtyOne.take(30))
        assertEquals(30, requested.size)
    }

    @Test
    fun aListedSymbolRequestOverridesTheIndexMembers() {
        val record =
            runner(scope = TradingScope.INDEX_MEMBERS, members = members(45), watch = emptyList())
                .run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = true, symbols = listOf("5930", "A000660"))
        assertEquals(listOf("005930", "000660"), requested.map { it.value })
        assertTrue(record.result.tradeCount + record.result.openPositions.size >= 1)
    }

    @Test
    fun staleOrMissingMembersMakeAnIndexBacktestRefuse() {
        assertFailsWith<BacktestRequestInvalid> {
            runner(scope = TradingScope.INDEX_MEMBERS, watch = emptyList()).run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), true)
        }
        // 구성 종목을 받은 지 한 달이 지났다(기본 14일).
        val old = members(5, refreshedAt = Instant.parse("2026-10-01T00:00:00Z"))
        assertFailsWith<BacktestRequestInvalid> {
            runner(scope = TradingScope.INDEX_MEMBERS, members = old, watch = emptyList())
                .run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), true)
        }
        assertEquals(emptyList(), requested)
    }

    @Test
    fun theJudgmentVariantFetchesBarsOnlyForQualifyingMembers() {
        val qualifying =
            listOf(
                JudgmentInput(
                    "j1",
                    Symbol("000003"),
                    Market.KR,
                    JudgmentDirection.POSITIVE,
                    java.math.BigDecimal("0.9"),
                    "jev",
                    Instant.parse("2026-10-20T01:00:00Z"),
                    false,
                    false,
                    false,
                    true,
                ),
                JudgmentInput(
                    "j2",
                    Symbol("000004"),
                    Market.KR,
                    JudgmentDirection.POSITIVE,
                    java.math.BigDecimal("0.95"),
                    "jev",
                    Instant.parse("2026-10-20T01:00:00Z"),
                    false,
                    false,
                    false,
                    true,
                ),
                // 구성 종목이 아니다.
                JudgmentInput(
                    "j3",
                    Symbol("999999"),
                    Market.KR,
                    JudgmentDirection.POSITIVE,
                    java.math.BigDecimal("0.99"),
                    "jev",
                    Instant.parse("2026-10-20T01:00:00Z"),
                    false,
                    false,
                    false,
                    true,
                ),
                // 확률이 낮다.
                JudgmentInput(
                    "j4",
                    Symbol("000005"),
                    Market.KR,
                    JudgmentDirection.POSITIVE,
                    java.math.BigDecimal("0.5"),
                    "jev",
                    Instant.parse("2026-10-20T01:00:00Z"),
                    false,
                    false,
                    false,
                    true,
                ),
            )
        val history =
            object : StoredJudgmentHistory {
                override fun judgments(
                    from: Instant,
                    to: Instant,
                ) = qualifying

                override fun nasdaqReadings(
                    from: Instant,
                    to: Instant,
                ): List<IndicatorReading> = emptyList()
            }
        val record =
            runner(history = null, scope = TradingScope.INDEX_MEMBERS, members = members(10), watch = emptyList(), stored = history)
                .run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = false)
        assertEquals(false, record.priceOnly)
        assertEquals(listOf("000004", "000003"), requested.map { it.value }) // 확률이 높은 순
    }

    @Test
    fun aJudgmentModeBacktestRefusesWhenEveryMemberMarketIsStale() {
        val stale = members(10, refreshedAt = Instant.parse("2026-10-01T00:00:00Z")) // 오늘(2026-11-20) 기준 한 달 전
        val j =
            JudgmentInput(
                "j1",
                Symbol("000003"),
                Market.KR,
                JudgmentDirection.POSITIVE,
                java.math.BigDecimal("0.9"),
                "jev",
                Instant.parse("2026-10-20T01:00:00Z"),
                false,
                false,
                false,
                true,
            )
        val history =
            object : StoredJudgmentHistory {
                override fun judgments(
                    from: Instant,
                    to: Instant,
                ) = listOf(j)

                override fun nasdaqReadings(
                    from: Instant,
                    to: Instant,
                ): List<IndicatorReading> = emptyList()
            }
        val e =
            assertFailsWith<BacktestRequestInvalid> {
                runner(history = null, scope = TradingScope.INDEX_MEMBERS, members = stale, watch = emptyList(), stored = history)
                    .run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = false)
            }
        assertTrue(e.message!!.contains("stale") || e.message!!.contains("older"))
        assertEquals(emptyList(), requested)
    }

    @Test
    fun theSymbolCapIsCheckedBeforeAnySymbolIsParsed() {
        val many = (1..31).map { "not a symbol $it" }
        val e =
            assertFailsWith<BacktestRequestInvalid> {
                runner().run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), true, symbols = many)
            }
        assertTrue(e.message!!.contains("limited"))
    }

    @Test
    fun judgmentModeAlsoCapsAMarketAtOneHundredMembers() {
        fun j(sym: String) =
            JudgmentInput(
                "j$sym",
                Symbol(sym),
                Market.KR,
                JudgmentDirection.POSITIVE,
                java.math.BigDecimal("0.9"),
                "jev",
                Instant.parse("2026-10-20T01:00:00Z"),
                false,
                false,
                false,
                true,
            )
        val history =
            object : StoredJudgmentHistory {
                override fun judgments(
                    from: Instant,
                    to: Instant,
                ) = (1..120).map { j("%06d".format(it)) }

                override fun nasdaqReadings(
                    from: Instant,
                    to: Instant,
                ): List<IndicatorReading> = emptyList()
            }
        runner(history = null, scope = TradingScope.INDEX_MEMBERS, members = members(130), watch = emptyList(), stored = history)
            .run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = false)
        assertEquals(100, requested.size)
    }

    @Test
    fun judgmentsOfAnotherModelOrWithheldOnesDoNotSelectBacktestTargets() {
        fun j(
            id: String,
            sym: String,
            model: String = "jev",
            withheld: Boolean = false,
        ) = JudgmentInput(
            id,
            Symbol(sym),
            Market.KR,
            JudgmentDirection.POSITIVE,
            java.math.BigDecimal("0.9"),
            model,
            Instant.parse("2026-10-20T01:00:00Z"),
            withheld,
            false,
            false,
            true,
        )
        val history =
            object : StoredJudgmentHistory {
                override fun judgments(
                    from: Instant,
                    to: Instant,
                ) = listOf(j("a", "000001"), j("b", "000002", model = "kev"), j("c", "000003", withheld = true))

                override fun nasdaqReadings(
                    from: Instant,
                    to: Instant,
                ): List<IndicatorReading> = emptyList()
            }
        runner(history = null, scope = TradingScope.INDEX_MEMBERS, members = members(10), watch = emptyList(), stored = history)
            .run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = false)
        assertEquals(listOf("000001"), requested.map { it.value })
    }
}
