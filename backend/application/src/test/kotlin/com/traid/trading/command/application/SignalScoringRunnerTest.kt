package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.BreakoutKind
import com.traid.trading.command.domain.vo.ChartSignal
import com.traid.trading.command.domain.vo.ChartSignalKind
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.PricePoint
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.MathContext
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 일봉은 손으로 만든 합성 데이터이고 규칙의 수익성에 대한 증거가 아니다. */
class SignalScoringRunnerTest {
    private fun bd(v: Int) = BigDecimal(v)

    private val to = LocalDate.of(2026, 11, 20)
    private val from = to.minusDays(119)
    private val dates: List<LocalDate> =
        generateSequence(from.minusDays(160)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .filter { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
            .toList()

    private fun bars(closes: List<Int>): List<DailyBar> =
        closes.mapIndexed { i, close ->
            val open = if (i == 0) close else closes[i - 1]
            DailyBar(dates[i], bd(open), bd(close), bd(maxOf(open, close) + 100), bd(minOf(open, close) - 100), bd(1000))
        }

    private fun vShape(
        signal: Int,
        after: List<Int>,
    ): List<DailyBar> =
        bars(
            dates.indices.map { i ->
                when {
                    i <= signal - 20 -> 10_000
                    i <= signal - 5 -> 10_000 - 200 * (i - (signal - 20))
                    i <= signal -> listOf(7_050, 7_100, 7_150, 7_200, 7_300)[i - (signal - 4)]
                    else -> after[minOf(i - signal - 1, after.size - 1)]
                }
            },
        )

    private val up = Symbol("000001")
    private val down = Symbol("000002")
    private val flat = Symbol("000003")

    private val data: Map<Symbol, List<DailyBar>> =
        mapOf(
            up to vShape(dates.size - 30, listOf(7_500, 7_700, 7_900, 8_100, 8_300, 8_500)),
            down to vShape(dates.size - 40, listOf(7_100, 6_900, 6_700, 6_500)),
            flat to bars(dates.map { 10_000 }),
        )

    private val asked = mutableListOf<Triple<Symbol, LocalDate, LocalDate>>()

    private fun source(series: Map<Symbol, List<DailyBar>>) =
        BacktestBarSource { symbol, _, f, t ->
            asked += Triple(symbol, f, t)
            series.getValue(symbol).filter { !it.date.isBefore(f) && !it.date.isAfter(t) }
        }

    private val saturday: Clock = Clock.fixed(Instant.parse("2026-11-21T00:00:00Z"), ZoneOffset.UTC)

    private fun membership(clock: Clock) =
        IndexMembership(
            listOf(
                IndexMemberSet(
                    "KOSPI200",
                    Market.KR,
                    clock.instant().minus(Duration.ofDays(1)),
                    null,
                    listOf(up, down, flat).mapIndexed { i, s -> IndexMember("KOSPI200", Market.KR, s, "kr${s.value}", 30.0 - i) },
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

    private class MemoryScores : SignalScoreStore {
        var last: SignalScoreRecord? = null

        override fun save(record: SignalScoreRecord) {
            last = record
        }

        override fun latest(): SignalScoreRecord? = last
    }

    private val live = RuleSet(version = "fixture", primaryModel = "jev", scope = TradingScope.INDEX_MEMBERS)

    private val indexAsked = mutableListOf<Triple<Market, LocalDate, LocalDate>>()

    private fun backtests(
        series: Map<Symbol, List<DailyBar>> = data,
        clock: Clock = saturday,
        store: BacktestResultStore = NoStore(),
        index: List<DailyBar>? = null,
        indexFails: Boolean = false,
    ) = BacktestRunner(
        live,
        TradingLimits(),
        { emptyList() },
        source(series),
        noHistory,
        store,
        { BigDecimal("1400") },
        clock,
        { membership(clock) },
        { market, f, t ->
            indexAsked += Triple(market, f, t)
            check(!indexFails) { "index down" }
            index.orEmpty().filter { !it.date.isBefore(f) && !it.date.isAfter(t) }
        },
    )

    /** 진짜 탐지기를 감싸서 무엇을 보고 무엇을 냈는지 적는다. */
    private class Spy(
        val inner: ChartSignalDetector,
    ) : ChartSignalDetector by inner {
        val calls = mutableListOf<Pair<Symbol, List<DailyCandle>>>()
        val hits = mutableListOf<ChartSignal>()

        override fun detect(
            target: Instrument,
            candles: List<DailyCandle>,
        ): ChartSignal? {
            calls += target.symbol to candles.toList()
            return inner.detect(target, candles)?.also { hits += it }
        }
    }

    private fun scorer(
        series: Map<Symbol, List<DailyBar>> = data,
        clock: Clock = saturday,
        store: SignalScoreStore = MemoryScores(),
        spies: MutableList<Spy> = mutableListOf(),
    ) = SignalScoringRunner(backtests(series, clock), store, clock) { rules ->
        ChartSignalDetector.all(rules).map { Spy(it) }.also { spies += it }
    }

    @Test
    fun everySignalIsDetectedFromBarsUpToItsOwnDayOnly() {
        val spies = mutableListOf<Spy>()
        scorer(spies = spies).run(from, to)
        val inRange = dates.filter { !it.isBefore(from) && !it.isAfter(to) }
        for (spy in spies) {
            for (symbol in listOf(up, down, flat)) {
                val seen = spy.calls.filter { it.first == symbol }.map { it.second }
                assertEquals(inRange, seen.map { it.last().date }, "${spy.kind} scans each day once for ${symbol.value}")
                for (candles in seen) {
                    val upToThatDay = data.getValue(symbol).filter { !it.date.isAfter(candles.last().date) }
                    assertEquals(upToThatDay.takeLast(spy.lookbackBars).map { it.date }, candles.map { it.date })
                }
            }
        }
    }

    @Test
    fun changingLaterBarsDoesNotChangeEarlierSignals() {
        val cutoff = dates[dates.size - 25]
        val wild =
            data.mapValues { (_, list) ->
                list.mapIndexed { i, b ->
                    if (b.date.isAfter(cutoff)) {
                        val p = bd(if (i % 2 == 0) 30_000 else 3_000)
                        DailyBar(b.date, p, p, p.add(bd(500)), p.subtract(bd(500)), bd(50_000))
                    } else {
                        b
                    }
                }
            }
        val calm = mutableListOf<Spy>()
        val stormy = mutableListOf<Spy>()
        scorer(spies = calm).run(from, to)
        scorer(series = wild, spies = stormy).run(from, to)
        for ((a, b) in calm.zip(stormy)) {
            val before = { s: Spy ->
                s.calls.filter {
                    !it.second
                        .last()
                        .date
                        .isAfter(cutoff)
                }
            }
            assertEquals(before(a), before(b), "${a.kind}: the same inputs up to the cutoff")
            assertEquals(a.hits.filter { !it.barDate.isAfter(cutoff) }, b.hits.filter { !it.barDate.isAfter(cutoff) })
        }
        assertTrue(calm.flatMap { it.hits }.any { !it.barDate.isAfter(cutoff) }, "the fixture has a signal before the cutoff")
    }

    @Test
    fun theFirstSignalOfEachSymbolTradesLikeTheBacktesterWithoutLimitsInTheWay() {
        val record = scorer().run(from, to)
        val rebound = record.kinds.single { it.kind == ChartSignalKind.REBOUND && !it.marketTrendGate }
        assertEquals("entry.rebound", rebound.ruleId)
        val trades =
            backtests()
                .run(from, to, true, entryPaths = listOf("entry.rebound"))
                .result.trades
        assertEquals(setOf(up, down), trades.map { it.symbol }.toSet())
        for (trade in trades.groupBy { it.symbol }.map { it.value.minBy { t -> t.entryAt } }) {
            val first = rebound.signals.filter { it.symbol == trade.symbol }.minBy { it.barDate }
            assertEquals(MarketSessions.tradingDateOf(Market.KR, trade.entryAt), first.outcome.entryDate)
            assertEquals(0, trade.entryPrice.compareTo(first.outcome.entryPrice), "entry of ${trade.symbol.value}")
            assertEquals(MarketSessions.tradingDateOf(Market.KR, trade.exitAt), first.outcome.exitDate)
            assertEquals(0, trade.exitPrice.compareTo(first.outcome.exitPrice), "exit of ${trade.symbol.value}")
        }
    }

    @Test
    fun theExcessReturnTakesOffCostsAndTheEqualWeightReturnOfTheScoredMembers() {
        val record = scorer().run(from, to)
        val signals = record.kinds.filter { !it.marketTrendGate }.flatMap { it.signals }
        assertTrue(signals.isNotEmpty())
        for (s in signals) {
            val o = s.outcome
            val members =
                data.values.mapNotNull { list ->
                    val entry = list.firstOrNull { it.date == o.entryDate } ?: return@mapNotNull null
                    val exitBar = list.firstOrNull { it.date == o.exitDate } ?: return@mapNotNull null
                    val exit = if (o.exitPoint == PricePoint.OPEN) exitBar.open else exitBar.close
                    exit.subtract(entry.open).multiply(BigDecimal(100)).divide(entry.open, MathContext.DECIMAL64)
                }
            val benchmark = members.fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(members.size), MathContext.DECIMAL64)
            assertEquals(0, benchmark.compareTo(s.membersReturnPct))
            assertEquals(0, o.netReturnPct.compareTo(o.grossReturnPct.subtract(BigDecimal("0.3"))))
            assertEquals(0, s.excessOverMembersPct.compareTo(o.netReturnPct.subtract(benchmark)))
        }
    }

    @Test
    fun theRecordHasEveryKindAndIsStored() {
        val store = MemoryScores()
        val record = scorer(store = store).run(from, to)
        assertEquals(record, store.last)
        assertEquals(
            listOf(
                ChartSignalKind.BREAKOUT to false,
                ChartSignalKind.BREAKOUT to true,
                ChartSignalKind.PULLBACK to false,
                ChartSignalKind.PULLBACK to true,
                ChartSignalKind.REBOUND to false,
                ChartSignalKind.REBOUND to true,
            ),
            record.kinds.map { it.kind to it.marketTrendGate },
        )
        assertEquals("entry.pullback", record.kinds.first { it.kind == ChartSignalKind.PULLBACK }.ruleId)
        assertEquals("fixture", record.ruleSetVersion)
        assertEquals(3, record.targets)
        for (k in record.kinds) {
            assertEquals(k.signals.size, k.summary.signals)
            assertEquals(k.scored, k.signals.size)
            assertEquals(false, k.signalsTruncated)
            assertEquals(
                k.detected,
                k.scored + k.overlapping + k.notEntered.values.sum() + k.unfinished + k.unscored + k.trendGateBlocked.values.sum(),
            )
            assertEquals(k.signals.size, k.exitRules.values.sum())
            assertEquals(false, k.summary.passed, "far fewer than 300 signals")
        }
        val (off, on) = record.kinds.filter { it.kind == ChartSignalKind.REBOUND }
        assertTrue(off.detected > 0)
        assertEquals(off.detected, on.detected)
        assertEquals(mapOf("market_trend_unknown" to off.detected), on.trendGateBlocked, "no index bars: every signal is blocked")
        assertEquals(0, on.scored)
        assertEquals(mapOf(Market.KR to 0), record.indexBars)
    }

    /** [flat] 종목에만 정한 날 신호를 낸다. 일봉이 평평해서 진입하면 최대 보유(10거래일) 날 시가에 판다. */
    private class Stub(
        override val kind: ChartSignalKind,
        private val target: Symbol,
        private val on: Map<LocalDate, List<Double>>,
    ) : ChartSignalDetector {
        override val ruleId: String get() = "stub.${kind.name}"
        override val lookbackBars: Int get() = 90

        override fun detect(
            target: Instrument,
            candles: List<DailyCandle>,
        ): ChartSignal? {
            if (target.symbol != this.target) return null
            val day = candles.last().date
            val levels = on[day] ?: return null
            return when (kind) {
                ChartSignalKind.BREAKOUT ->
                    ChartSignal.Breakout(
                        BreakoutHit(
                            target.symbol,
                            target.market,
                            target.name,
                            day,
                            BreakoutKind.RESISTANCE,
                            9_800.0,
                            2,
                            10_000.0,
                            200.0,
                            2.0,
                            9_500.0,
                            levels,
                        ),
                    )
                ChartSignalKind.PULLBACK -> error("not stubbed")
                ChartSignalKind.REBOUND ->
                    ChartSignal.Rebound(
                        ReboundHit(
                            target.symbol,
                            target.market,
                            target.name,
                            day,
                            10_000.0,
                            200.0,
                            9_900.0,
                            12_000.0,
                            9_000.0,
                            9_500.0,
                            levels,
                        ),
                    )
            }
        }
    }

    private val room = listOf(9_500.0, 11_500.0)
    private val noRoom = listOf(9_500.0, 10_100.0)

    private fun stubScorer(
        breakouts: Map<Int, List<Double>>,
        rebounds: Map<Int, List<Double>> = emptyMap(),
        listLimit: Int = SignalScoringRunner.MAX_LISTED_SIGNALS,
        index: List<DailyBar>? = null,
        indexFails: Boolean = false,
    ) = SignalScoringRunner(backtests(index = index, indexFails = indexFails), MemoryScores(), saturday, listLimit) {
        listOf(
            Stub(ChartSignalKind.BREAKOUT, flat, breakouts.mapKeys { dates[it.key] }),
            Stub(ChartSignalKind.REBOUND, flat, rebounds.mapKeys { dates[it.key] }),
        )
    }

    @Test
    fun aSymbolIsScoredAgainOnlyAfterItsVirtualTradeHasClosedAndEachKindHoldsOnItsOwn() {
        val s = dates.size - 60
        val last = dates.size - 1
        val record =
            stubScorer(
                breakouts =
                    mapOf(
                        s to room,
                        s + 1 to room,
                        s + 11 to room,
                        s + 12 to room,
                        s + 30 to noRoom,
                        s + 31 to room,
                        last - 4 to room,
                        last - 2 to room,
                    ),
                rebounds = mapOf(s to room, s + 1 to room),
            ).run(from, to)
        val breakout = record.kinds.single { it.kind == ChartSignalKind.BREAKOUT && !it.marketTrendGate }
        assertEquals(8, breakout.detected)
        assertEquals(listOf(dates[s + 31], dates[s + 12], dates[s]), breakout.signals.map { it.barDate }, "most recent first")
        assertEquals(
            dates[s + 11],
            breakout.signals
                .last()
                .outcome.exitDate,
            "the first trade sells on the eleventh bar",
        )
        assertEquals(3, breakout.overlapping, "the next day, the exit day itself, and a signal while an unfinished trade is held")
        assertEquals(mapOf("not_enough_room" to 1), breakout.notEntered, "a signal that was not bought does not block the next day")
        assertEquals(1, breakout.unfinished)
        assertEquals(3, breakout.scored)
        assertEquals(3, breakout.summary.signals)
        val rebound = record.kinds.single { it.kind == ChartSignalKind.REBOUND && !it.marketTrendGate }
        assertEquals(1, rebound.scored, "the rebound kind is held separately from the breakout on the same day")
        assertEquals(1, rebound.overlapping)
    }

    @Test
    fun theListedSignalsAreCappedToTheMostRecentButTheStatisticsUseAll() {
        val s = dates.size - 60
        val record = stubScorer(breakouts = mapOf(s to room, s + 12 to room, s + 31 to room), listLimit = 2).run(from, to)
        val breakout = record.kinds.single { it.kind == ChartSignalKind.BREAKOUT && !it.marketTrendGate }
        assertEquals(3, breakout.scored)
        assertEquals(3, breakout.summary.signals)
        assertEquals(3, breakout.exitRules.values.sum())
        assertEquals(listOf(dates[s + 31], dates[s + 12]), breakout.signals.map { it.barDate })
        assertEquals(true, breakout.signalsTruncated)
        assertEquals(500, SignalScoringRunner.MAX_LISTED_SIGNALS)
    }

    /** 날마다 1씩 오르는 지수라 60일 이동평균 위다. [downOn]의 날만 종가를 크게 떨어뜨려 관문을 닫는다. */
    private fun index(downOn: Set<LocalDate> = emptySet()): List<DailyBar> =
        dates.mapIndexed { i, d ->
            val close = bd(if (d in downOn) 100 else 2_500 + i)
            DailyBar(d, close, close)
        }

    @Test
    fun aFailingIndexSourceIsRecordedAndBlocksEveryGatedSignal() {
        val s = dates.size - 60
        val record = stubScorer(breakouts = mapOf(s to room), indexFails = true).run(from, to)
        assertEquals(mapOf(Market.KR to "IllegalStateException"), record.indexErrors)
        assertEquals(mapOf(Market.KR to 0), record.indexBars)
        val (off, on) = record.kinds.filter { it.kind == ChartSignalKind.BREAKOUT }
        assertEquals(1, off.scored)
        assertEquals(mapOf(Rejection.MARKET_TREND_UNKNOWN to 1), on.trendGateBlocked)
    }

    @Test
    fun withTheTrendGateOnASignalOnAClosedDayIsBlockedAndNoLongerHoldsTheNextOne() {
        val s = dates.size - 60
        val gated = stubScorer(breakouts = mapOf(s to room, s + 1 to room), index = index(downOn = setOf(dates[s]))).run(from, to)
        val (off, on) = gated.kinds.filter { it.kind == ChartSignalKind.BREAKOUT }
        assertEquals(listOf(dates[s]), off.signals.map { it.barDate })
        assertEquals(1, off.overlapping)
        assertEquals(listOf(dates[s + 1]), on.signals.map { it.barDate }, "the blocked signal does not hold the next day's")
        assertEquals(0, on.overlapping)
        assertEquals(mapOf(Rejection.MARKET_TREND_DOWN to 1), on.trendGateBlocked)
        assertEquals(2, on.detected)
        assertTrue(gated.indexBars.getValue(Market.KR) > 60)
        assertEquals(emptyMap(), gated.indexErrors)
        assertEquals(listOf(Market.KR), indexAsked.map { it.first }, "one index request per run")
        assertEquals(from.minusDays(SignalScoringRunner.WARMUP_DAYS), indexAsked.single().second)
    }

    @Test
    fun withAnIndexAlwaysAboveItsAverageTheGateChangesNothing() {
        val s = dates.size - 60
        val record = stubScorer(breakouts = mapOf(s to room, s + 12 to room), index = index()).run(from, to)
        val (off, on) = record.kinds.filter { it.kind == ChartSignalKind.BREAKOUT }
        assertEquals(off.copy(marketTrendGate = true), on)
    }

    @Test
    fun aBarThatMayStillBeTradingIsNotUsed() {
        val friday = Clock.fixed(Instant.parse("2026-11-20T03:00:00Z"), ZoneOffset.UTC)
        val spies = mutableListOf<Spy>()
        scorer(clock = friday, spies = spies).run(from, to)
        assertTrue(spies.flatMap { it.calls }.isNotEmpty())
        assertTrue(spies.flatMap { it.calls }.none { (_, c) -> c.any { it.date == to } }, "today's bar is left out")
    }

    @Test
    fun theDefaultRangeIsTwoYearsAndTheRangeIsBounded() {
        val record = scorer().run()
        assertEquals(LocalDate.of(2026, 11, 21), record.to)
        assertEquals(LocalDate.of(2024, 11, 21), record.from)
        assertTrue(asked.all { it.second == LocalDate.of(2024, 11, 21).minusDays(SignalScoringRunner.WARMUP_DAYS) })
        assertEquals(3, asked.size, "one request per symbol")
        assertFailsWith<BacktestRequestInvalid> { scorer().run(to.minusYears(4), to) }
        assertFailsWith<BacktestRequestInvalid> { scorer().run(to, from) }
    }
}
