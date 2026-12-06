package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.MarketTrendGate
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PullbackRule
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
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 일봉은 손으로 만든 합성 데이터이고 규칙의 수익성에 대한 증거가 아니다. 75봉 동안 오르다 눌린 뒤 마지막 봉에서 다시 오른다. */
class PullbackPathTest {
    private val hynix = Symbol("000660")
    private val naver = Symbol("035420")
    private val wed = LocalDate.of(2026, 11, 18)

    private fun bd(v: Int) = BigDecimal(v)

    private val pullbackOn =
        RuleSet(
            version = "v4",
            primaryModel = "jev",
            scope = TradingScope.INDEX_MEMBERS,
            entry = EntryRule(enabled = false),
            pullback = PullbackRule(enabled = true),
        )

    private val shape: List<Int> =
        (0 until 75).map { 5_000 + 50 * it } +
            listOf(8_650, 8_600, 8_550, 8_500, 8_450, 8_400, 8_350, 8_300, 8_250, 8_200, 8_150, 8_150, 8_150, 8_150) +
            8_300

    private fun pullbackCandles(end: LocalDate): List<DailyCandle> =
        shape.mapIndexed { i, close ->
            val open = if (i == 0) close else shape[i - 1]
            DailyCandle(
                end.minusDays((shape.size - 1 - i).toLong()),
                bd(open),
                bd(maxOf(open, close) + 50),
                bd(minOf(open, close) - 50),
                bd(close),
                bd(1000),
            )
        }

    private fun flatCandles(end: LocalDate): List<DailyCandle> =
        (0 until 100).map { DailyCandle(end.minusDays((99 - it).toLong()), bd(10_000), bd(10_100), bd(9_900), bd(10_000), bd(1000)) }

    private fun Rig.pullbackScene() {
        watch.clear()
        members =
            IndexMembership(
                listOf(
                    IndexMemberSet(
                        "KOSPI200",
                        Market.KR,
                        clock.now.minus(Duration.ofDays(1)),
                        null,
                        listOf(SAMSUNG, hynix, naver).mapIndexed {
                            i,
                            s,
                            ->
                            IndexMember("KOSPI200", Market.KR, s, "n${s.value}", 100.0 - i)
                        },
                    ),
                ),
            )
        quotes.candles[SAMSUNG] = pullbackCandles(wed)
        quotes.candles[hynix] = flatCandles(wed)
        quotes.candles[naver] = flatCandles(wed)
        price("8300")
        quotes.closes[SAMSUNG] = pullbackCandles(wed).takeLast(20).map { DailyClose(it.date, it.close) }
    }

    private val Rig.entries get() = store.orders.all().filter { it.kind == OrderKind.ENTRY }

    private fun indexCloses(step: Int) =
        IndexCloseSource { _, before, count ->
            (0 until 100)
                .map {
                    DailyClose(wed.minusDays((99 - it).toLong()), bd(2_500 + step * it))
                }.filter { it.date.isBefore(before) }
                .takeLast(count)
        }

    @Test
    fun aSwitchedOffPullbackPathIsNeitherScannedNorBought() {
        val rig = Rig(rules = pullbackOn.copy(pullback = PullbackRule(enabled = false)))
        rig.pullbackScene()
        val reports = (1..4).map { rig.cycle.run() }
        assertTrue(
            rig.store.orders
                .all()
                .isEmpty(),
            "no order of any kind",
        )
        assertTrue(rig.quotes.candleCalls.isEmpty(), "the cycle does not scan for pullbacks")
        assertTrue(
            reports
                .last()
                .selection!!
                .paths
                .none { it.id == "entry.pullback" },
            "the status has no pullback path",
        )
        assertTrue(reports.all { it.failures.isEmpty() })
    }

    @Test
    fun theEngineCycleBuysThroughThePullbackPathWithLevelExitsWhenTheRulesTurnItOn() {
        val rig = Rig(rules = pullbackOn)
        rig.pullbackScene()
        rig.cycle.run()
        assertTrue(rig.entries.isEmpty())
        val second = rig.cycle.run()
        val entry = rig.entries.single()
        assertEquals("entry.pullback", entry.ruleId)
        val v = entry.inputSnapshot.values
        assertEquals("pullback", v["path"])
        assertEquals("pullback:005930:2026-11-18", v["hitId"])
        assertEquals("LEVEL", v["exitPolicy"])
        assertEquals("8100.0000", v["pullbackLow"])
        val path = second.selection!!.paths.first { it.id == "entry.pullback" }
        assertEquals(1, path.candidates)
        assertEquals(1, path.entered)
        assertEquals(2, path.scans.single().rejections["not_in_uptrend"], "the flat members are not in an uptrend")

        rig.cycle.run()
        val position = rig.store.positions.find(PaperBook.RULES, SAMSUNG)!!
        assertEquals(ExitPolicy.LEVEL, position.exitPolicy)
        assertTrue(position.stopPrice!! < bd(8_100), "the stop is below the pullback low, got ${position.stopPrice}")
        assertEquals(10, position.maxHoldingTradingDays)
        assertTrue(
            rig.store.orders
                .all()
                .any { it.kind == OrderKind.PROTECTIVE && it.symbol == SAMSUNG },
            "a protective stop is paired",
        )
    }

    @Test
    fun withTheMarketTrendGateTheCycleBuysOnlyWhenTheIndexIsAboveItsAverage() {
        val gated = pullbackOn.copy(marketTrendGate = MarketTrendGate(enabled = true))

        val rising = Rig(rules = gated, indexCloses = indexCloses(+1))
        rising.pullbackScene()
        repeat(2) { rising.cycle.run() }
        assertEquals(listOf("entry.pullback"), rising.entries.map { it.ruleId })

        val falling = Rig(rules = gated, indexCloses = indexCloses(-1))
        falling.pullbackScene()
        val blocked = (1..2).map { falling.cycle.run() }.last()
        assertTrue(falling.entries.isEmpty())
        assertEquals(
            1,
            blocked.selection!!
                .paths
                .first { it.id == "entry.pullback" }
                .rejections["market_trend_down"],
        )

        val none = Rig(rules = gated)
        none.pullbackScene()
        val unknown = (1..2).map { none.cycle.run() }.last()
        assertTrue(none.entries.isEmpty(), "no index closes, no buys")
        assertEquals(
            1,
            unknown.selection!!
                .paths
                .first { it.id == "entry.pullback" }
                .rejections["market_trend_unknown"],
        )
    }

    @Test
    fun aClosedTrendGateBlocksThePullbackEntryButTheSameCycleStillSellsAHoldingAtItsStop() {
        val rig = Rig(rules = pullbackOn.copy(marketTrendGate = MarketTrendGate(enabled = true)), indexCloses = indexCloses(-1))
        rig.pullbackScene()
        rig.store.positions.save(
            Position(
                PaperBook.RULES,
                symbol = hynix,
                market = Market.KR,
                quantity = 10,
                avgCost = bd(10_000),
                entryFee = BigDecimal.ZERO,
                openedAt = rig.clock.now.minus(Duration.ofDays(1)),
                entryRuleId = "entry.breakout",
                entryOrderId = OrderId("o-old"),
            ),
        )
        rig.price("9000", hynix)
        val reports = (1..2).map { rig.cycle.run() }
        assertTrue(rig.entries.isEmpty(), "the closed gate blocks the pullback entry")
        val exits =
            rig.store.orders
                .all()
                .filter { it.symbol == hynix && it.kind != OrderKind.ENTRY }
        assertTrue(exits.any { it.kind == OrderKind.EXIT && it.ruleId == "exit.stop_loss" }, "the stop-loss exit still goes out: $exits")
        assertTrue(exits.any { it.kind == OrderKind.PROTECTIVE }, "the protective order is still placed: $exits")
        assertEquals(
            1,
            reports
                .last()
                .selection!!
                .paths
                .first { it.id == "entry.pullback" }
                .rejections["market_trend_down"],
        )
    }

    @Test
    fun aPullbackEntryGoesThroughTheKillSwitchAndTheLimitsLikeEveryOtherEntry() {
        val paused = Rig(rules = pullbackOn)
        paused.pullbackScene()
        paused.cycle.run()
        paused.killed = true
        paused.pauseOnly = true
        val report = paused.cycle.run()
        assertTrue(paused.entries.isEmpty(), "no pullback entry while entries are paused")
        assertEquals(
            1,
            report.selection!!
                .paths
                .first { it.id == "entry.pullback" }
                .rejections["entries_blocked"],
        )

        val full = Rig(rules = pullbackOn, limits = TradingLimits(maxOrdersPerDay = 1))
        full.pullbackScene()
        full.cycle.run()
        full.store.ledgers.save(DailyLedger(PaperBook.RULES, DailyLedger.dateOf(full.clock.instant()), ordersSubmitted = 1))
        val limited = full.cycle.run()
        val refused = limited.intents.single { it.ruleId == "entry.pullback" }
        assertEquals("REFUSED", refused.outcome)
        assertEquals("ORDER_COUNT", refused.detail, "the order gateway refuses it on the same daily limit")
        assertTrue(full.broker.submits.isEmpty())
    }

    private val to = LocalDate.of(2026, 11, 20)
    private val from = to.minusDays(119)
    private val clock: Clock = SteppingClock(Instant.parse("2026-11-21T00:00:00Z"))
    private val dates: List<LocalDate> =
        generateSequence(from.minusDays(160)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .filter { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
            .toList()

    private fun bars(closes: List<Int>): List<DailyBar> =
        closes.mapIndexed { i, close ->
            val open = if (i == 0) close else closes[i - 1]
            DailyBar(dates[i], bd(open), bd(close), bd(maxOf(open, close) + 50), bd(minOf(open, close) - 50), bd(1000))
        }

    /** [signal]번째 봉에서 눌림목 신호가 나고, 그 뒤로는 [after] 종가를 따른다. */
    private fun withPullbackAt(
        signal: Int,
        after: List<Int>,
    ): List<DailyBar> {
        val first = signal - (shape.size - 1)
        return bars(
            dates.indices.map { i ->
                when {
                    i < first -> shape.first()
                    i <= signal -> shape[i - first]
                    else -> after[minOf(i - signal - 1, after.size - 1)]
                }
            },
        )
    }

    private val up = Symbol("000001")
    private val down = Symbol("000002")
    private val flat = Symbol("000003")

    private val data: Map<Symbol, List<DailyBar>> by lazy {
        mapOf(
            up to withPullbackAt(dates.size - 30, listOf(8_400, 8_550, 8_700, 8_850, 9_000)),
            down to withPullbackAt(dates.size - 40, listOf(8_250, 8_100, 7_900, 7_700)),
            flat to bars(dates.map { 10_000 }),
        )
    }

    private fun membership(symbols: List<Symbol>) =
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

    private class MemoryStore : BacktestResultStore {
        var last: BacktestRecord? = null

        override fun save(record: BacktestRecord) {
            last = record
        }

        override fun latest(): BacktestRecord? = last
    }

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

    private val live = RuleSet(version = "fixture", primaryModel = "jev", scope = TradingScope.INDEX_MEMBERS)

    private fun runner(
        symbols: List<Symbol>,
        store: BacktestResultStore = MemoryStore(),
        rules: RuleSet = live,
    ) = BacktestRunner(
        rules,
        TradingLimits(),
        { emptyList() },
        { symbol, _, f, t -> data.getValue(symbol).filter { !it.date.isBefore(f) && !it.date.isAfter(t) } },
        noHistory,
        store,
        { BigDecimal("1400") },
        clock,
        { membership(symbols) },
    )

    private val levelExitIds =
        setOf("exit.level_stop", "exit.trailing_stop", "exit.level_target", "protective.level_stop", "protective.trailing_stop")

    @Test
    fun aBacktestCanPickThePullbackPathAndTradesItWithLevelExits() {
        val record = runner(listOf(up, down, flat)).run(from, to, true, entryPaths = listOf("entry.pullback"))
        assertEquals(listOf("entry.pullback"), record.entryPaths)
        assertEquals(mapOf("entry.pullback" to ExitPolicy.LEVEL), record.exitByPath)
        val trades = record.result.trades
        assertEquals(setOf(up, down), trades.map { it.symbol }.toSet())
        assertTrue(trades.all { it.entryRuleId == "entry.pullback" })
        assertTrue(
            trades.all { it.exitRuleId in levelExitIds || it.exitRuleId == "exit.max_holding" },
            "got ${trades.map { it.exitRuleId }}",
        )
        val stopped = trades.first { it.symbol == down }
        assertTrue(stopped.exitRuleId in setOf("exit.level_stop", "protective.level_stop"), "got ${stopped.exitRuleId}")
        assertTrue(stopped.netPnlKrw.signum() < 0)
    }

    @Test
    fun aBacktestRunsWithoutTheNewsGateEvenWhenTheRulesTurnItOn() {
        val newsGateOn =
            live.copy(
                opinion =
                    com.traid.trading.command.domain.vo
                        .OpinionRule(model = "ollama:qwen3:30b"),
                entryNewsGate =
                    com.traid.trading.command.domain.vo
                        .EntryNewsGate(enabled = true),
            )
        val record = runner(listOf(up, down, flat), rules = newsGateOn).run(from, to, true, entryPaths = listOf("entry.pullback"))
        assertEquals(
            setOf(up, down),
            record.result.trades
                .map { it.symbol }
                .toSet(),
            "the backtest has no news inputs and does not close on them",
        )
    }

    @Test
    fun withoutPickingItABacktestDoesNotTradeThePullbackPathAndItNeedsIndexMembers() {
        val plain = runner(listOf(up, down, flat)).run(from, to, true)
        assertTrue(plain.result.trades.none { it.entryRuleId == "entry.pullback" })
        val e =
            assertFailsWith<BacktestRequestInvalid> {
                runner(listOf(up)).run(from, to, true, symbols = listOf("000001"), entryPaths = listOf("entry.pullback"))
            }
        assertTrue(BacktestRunner.PULLBACK_NEEDS_MEMBERS in e.message!!, "got ${e.message}")
        val unknown = assertFailsWith<BacktestRequestInvalid> { runner(listOf(up)).run(from, to, true, entryPaths = listOf("entry.nope")) }
        assertTrue("entry.pullback" in unknown.message!!, "the message lists the paths a backtest can pick")
    }
}
