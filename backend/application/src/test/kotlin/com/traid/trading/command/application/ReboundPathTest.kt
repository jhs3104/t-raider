package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.ChartFilterRule
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.ReboundRule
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 반등 경로(ADR-0024 2절)는 백테스트 전용이다: 운영 엔진의 순환은 `rebound.enabled`가 true여도 이 경로로 주문을 내지 않고,
 * 백테스트 변형은 이 경로와 차트 거름망을 켤 수 있다. 일봉은 손으로 만든 합성 데이터이고 규칙의 수익성에 대한 증거가 아니다.
 */
class ReboundPathTest {
    private val hynix = Symbol("000660")
    private val naver = Symbol("035420")
    private val wed = LocalDate.of(2026, 11, 18)

    private fun bd(v: Int) = BigDecimal(v)

    // ---- 엔진 순환 ----

    private val reboundOn =
        RuleSet(
            version = "v3",
            primaryModel = "jev",
            scope = TradingScope.INDEX_MEMBERS,
            entry = EntryRule(enabled = false),
            rebound = ReboundRule(enabled = true),
        )

    /** [end]까지 50개 일봉: 30봉 10,000원, 15봉 동안 7,000원까지 내리고(저가 6,900원), 5봉 동안 7,300원까지 되오른다. */
    private fun reboundCandles(end: LocalDate): List<DailyCandle> {
        val closes =
            List(30) { 10_000 } + (1..15).map { 10_000 - 200 * it } + listOf(7_050, 7_100, 7_150, 7_200, 7_300)
        return closes.mapIndexed { i, close ->
            val falling = i in 30 until 45
            DailyCandle(
                end.minusDays((closes.size - 1 - i).toLong()),
                bd(close),
                bd(close + if (falling) 200 else 100),
                bd(close - 100),
                bd(close),
                bd(1000),
            )
        }
    }

    private fun flatCandles(end: LocalDate): List<DailyCandle> =
        (0 until 50).map { DailyCandle(end.minusDays((49 - it).toLong()), bd(10_000), bd(10_100), bd(9_900), bd(10_000), bd(1000)) }

    private fun Rig.reboundScene() {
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
        quotes.candles[SAMSUNG] = reboundCandles(wed)
        quotes.candles[hynix] = flatCandles(wed)
        quotes.candles[naver] = flatCandles(wed)
        price("7300")
        quotes.closes[SAMSUNG] = reboundCandles(wed).takeLast(20).map { DailyClose(it.date, it.close) }
    }

    private val Rig.entries get() = store.orders.all().filter { it.kind == OrderKind.ENTRY }

    @Test
    fun theEngineCycleNeverOrdersThroughTheReboundPathEvenWhenTheRuleSaysEnabled() {
        // 검증기를 거치지 않고 만든 규칙이다(규칙 파일로는 이 값을 켤 수 없다). 그래도 순환은 반등 신호를 훑지도, 주문하지도 않는다.
        val rig = Rig(rules = reboundOn)
        rig.reboundScene()
        val reports = (1..4).map { rig.cycle.run() }
        assertTrue(
            rig.store.orders
                .all()
                .isEmpty(),
            "no order of any kind",
        )
        assertTrue(rig.quotes.candleCalls.isEmpty(), "the engine cycle does not scan for rebounds")
        assertTrue(reports.all { r -> r.intents.none { it.ruleId == "entry.rebound" } })
        assertTrue(
            reports
                .last()
                .selection!!
                .paths
                .none { it.id == "entry.rebound" },
            "the status has no rebound path",
        )
        assertTrue(reports.all { it.failures.isEmpty() })
    }

    @Test
    fun theSameSceneWithTheBacktestScannerBuysThroughTheReboundPath() {
        // 위 시험의 장면이 실제로 반등 신호라는 것과, 백테스트가 쓰는 조립에서만 주문이 나간다는 것을 보인다.
        val rig = Rig(rules = reboundOn, backtestRebound = true)
        rig.reboundScene()
        rig.cycle.run() // 훑는다(순환의 맨 끝). 신호는 다음 순환부터 쓴다.
        assertTrue(rig.entries.isEmpty())
        val second = rig.cycle.run()
        val entry = rig.entries.single()
        assertEquals("entry.rebound", entry.ruleId)
        val v = entry.inputSnapshot.values
        assertEquals("rebound", v["path"])
        assertEquals("rebound:005930:2026-11-18", v["hitId"])
        assertEquals("LEVEL", v["exitPolicy"])
        assertEquals("6900.0000", v["swingLow"])
        val path = second.selection!!.paths.first { it.id == "entry.rebound" }
        assertEquals(1, path.candidates)
        assertEquals(1, path.entered)
        assertEquals(2, path.scans.single().rejections["drawdown_too_small"])

        rig.cycle.run() // 체결과 보호 주문
        val position = assertNotNull(rig.store.positions.find(SAMSUNG))
        assertEquals(ExitPolicy.LEVEL, position.exitPolicy)
        val stop = assertNotNull(position.stopPrice)
        assertTrue(stop < bd(6_900), "the stop is below the swing low, got $stop")
        assertTrue(stop >= bd(7_300 * 92 / 100), "and within the -8% bound")
        assertEquals(10, position.maxHoldingTradingDays)
        assertEquals(
            stop,
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.PROTECTIVE }
                .limitPrice,
        )

        // 같은 신호로 다시 사지 않는다.
        rig.store.positions.delete(SAMSUNG)
        rig.broker.cancel(
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.PROTECTIVE }
                .id,
        )
        val after = (1..3).map { rig.cycle.run() }.last()
        assertEquals(1, rig.entries.size)
        assertEquals(
            1,
            after.selection!!
                .paths
                .first { it.id == "entry.rebound" }
                .rejections["rebound_already_used"],
        )
    }

    // ---- 백테스트 변형 ----

    private val to = LocalDate.of(2026, 11, 20)
    private val from = to.minusDays(119)
    private val clock: Clock = SteppingClock(Instant.parse("2026-11-21T00:00:00Z"))
    private val dates: List<LocalDate> =
        generateSequence(from.minusDays(160)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .filter { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
            .toList()

    private fun bars(
        closes: List<Int>,
        range: Int = 100,
        highs: Map<Int, Int> = emptyMap(),
    ): List<DailyBar> =
        closes.mapIndexed { i, close ->
            val open = if (i == 0) close else closes[i - 1]
            DailyBar(dates[i], bd(open), bd(close), bd(highs[i] ?: (maxOf(open, close) + range)), bd(minOf(open, close) - range), bd(1000))
        }

    /** [signal]번째 봉에서 반등 신호가 나는 V자 일봉. 그 뒤로는 [after]만큼씩 움직이다가 멈춘다. */
    private fun vShape(
        signal: Int,
        after: List<Int>,
    ): List<DailyBar> {
        val closes =
            dates.indices.map { i ->
                when {
                    i <= signal - 20 -> 10_000
                    i <= signal - 5 -> 10_000 - 200 * (i - (signal - 20))
                    i <= signal -> listOf(7_050, 7_100, 7_150, 7_200, 7_300)[i - (signal - 4)]
                    else -> after[minOf(i - signal - 1, after.size - 1)]
                }
            }
        return bars(closes)
    }

    private val up = Symbol("000001")
    private val down = Symbol("000002")
    private val flat = Symbol("000003")
    private val crowded = Symbol("000004")
    private val free = Symbol("000005")

    /** 천천히 오르는 종목(종가 109,200원에서 하루 2원씩). [spikes]가 true면 20봉마다 고가 111,000원을 찍어 그 자리에 저항선이 생긴다. */
    private fun slowRise(spikes: Boolean): List<DailyBar> =
        bars(
            dates.indices.map { 109_200 + 2 * it },
            range = 1_000,
            highs = if (spikes) dates.indices.filter { it % 20 == 10 }.associateWith { 111_000 } else emptyMap(),
        )

    private val data: Map<Symbol, List<DailyBar>> by lazy {
        mapOf(
            up to vShape(dates.size - 30, listOf(7_500, 7_700, 7_900, 8_100, 8_300, 8_500)),
            down to vShape(dates.size - 40, listOf(7_100, 6_900, 6_700, 6_500)),
            flat to bars(dates.map { 10_000 }),
            crowded to slowRise(spikes = true),
            free to slowRise(spikes = false),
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

    /** 운영 규칙 모양: 판정 경로만 켜져 있고 거름망과 반등 경로는 꺼져 있다(코드 기본값). */
    private val live = RuleSet(version = "fixture", primaryModel = "jev", scope = TradingScope.INDEX_MEMBERS)

    private fun runner(
        symbols: List<Symbol>,
        rules: RuleSet = live,
        store: BacktestResultStore = MemoryStore(),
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
    fun aBacktestCanPickTheReboundPathAndTradesItWithLevelExits() {
        val store = MemoryStore()
        val record = runner(listOf(up, down, flat), store = store).run(from, to, true, entryPaths = listOf("entry.rebound"))
        assertEquals(listOf("entry.rebound"), record.entryPaths)
        assertEquals(mapOf("entry.rebound" to ExitPolicy.LEVEL), record.exitByPath)
        assertEquals(ExitPolicy.LEVEL, record.exitPolicy)
        assertEquals(false, record.chartFilter)
        assertEquals(record, store.last)
        val trades = record.result.trades
        assertTrue(trades.isNotEmpty())
        assertTrue(trades.all { it.entryRuleId == "entry.rebound" })
        assertTrue(
            trades.all { it.exitRuleId in levelExitIds || it.exitRuleId == "exit.max_holding" },
            "got ${trades.map { it.exitRuleId }}",
        )
        assertEquals(setOf(up, down), trades.map { it.symbol }.toSet())
        // 되밀린 종목은 저점 아래 손절로 닫힌다. 손실은 위험 예산(15,000원) 언저리다.
        val stopped = trades.first { it.symbol == down }
        assertTrue(stopped.exitRuleId in setOf("exit.level_stop", "protective.level_stop"), "got ${stopped.exitRuleId}")
        assertTrue(stopped.exitPrice < bd(6_900))
        assertTrue(stopped.netPnlKrw.signum() < 0 && stopped.netPnlKrw > bd(-20_000), "got ${stopped.netPnlKrw}")
        // 같은 입력이면 같은 결과다.
        assertEquals(trades, runner(listOf(up, down, flat)).run(from, to, true, entryPaths = listOf("entry.rebound")).result.trades)
    }

    @Test
    fun withoutPickingItABacktestDoesNotTradeTheReboundPath() {
        val record = runner(listOf(up, down, flat)).run(from, to, true)
        assertEquals(listOf("entry.judgment_sma"), record.entryPaths)
        assertTrue(record.result.trades.none { it.entryRuleId == "entry.rebound" })
        assertEquals(false, record.chartFilter)
    }

    @Test
    fun theReboundVariantFollowsTheExitPolicyOverrideAndNeedsIndexMembers() {
        val fixed = runner(listOf(up, down, flat)).run(from, to, true, entryPaths = listOf("entry.rebound"), exitPolicy = "FIXED")
        assertEquals(mapOf("entry.rebound" to ExitPolicy.FIXED), fixed.exitByPath)
        assertTrue(fixed.result.trades.isNotEmpty())
        assertTrue(fixed.result.trades.none { it.exitRuleId in levelExitIds })
        val e =
            assertFailsWith<BacktestRequestInvalid> {
                runner(listOf(up, down, flat)).run(from, to, true, symbols = listOf("000001"), entryPaths = listOf("entry.rebound"))
            }
        assertTrue(BacktestRunner.REBOUND_NEEDS_MEMBERS in e.message!!, "got ${e.message}")
        val unknown = assertFailsWith<BacktestRequestInvalid> { runner(listOf(up)).run(from, to, true, entryPaths = listOf("entry.nope")) }
        assertTrue("entry.rebound" in unknown.message!!, "the message lists the paths a backtest can pick")
    }

    @Test
    fun aBacktestCanSwitchTheChartFilterOnAndItOnlyRemovesBuys() {
        val symbols = listOf(crowded, free)
        val judgmentPath = listOf("entry.judgment_sma")
        val off = runner(symbols).run(from, to, true, entryPaths = judgmentPath, exitPolicy = "FIXED")
        val on = runner(symbols).run(from, to, true, entryPaths = judgmentPath, exitPolicy = "FIXED", chartFilter = true)
        assertEquals(false, off.chartFilter)
        assertEquals(true, on.chartFilter)
        assertEquals(judgmentPath, on.entryPaths)
        assertEquals(ExitPolicy.FIXED, on.exitPolicy)
        // 끄면 두 종목을 모두 산다. 켜면 저항선 바로 아래에 있는 종목은 사지 않고, 위가 비어 있는 종목의 거래는 그대로다.
        assertEquals(
            setOf(crowded, free),
            off.result.trades
                .map { it.symbol }
                .toSet(),
        )
        assertEquals(
            setOf(free),
            on.result.trades
                .map { it.symbol }
                .toSet(),
        )
        assertEquals(off.result.trades.filter { it.symbol == free }, on.result.trades)
        assertTrue(on.result.trades.all { it.entryRuleId == "entry.judgment_sma" })
    }

    @Test
    fun theChartFilterVariantCanAlsoSwitchALiveFilterOffAndIsRefusedWithoutTheJudgmentPath() {
        val symbols = listOf(crowded, free)
        val liveOn = live.copy(entry = EntryRule(chartFilter = ChartFilterRule(enabled = true)))
        val asConfigured = runner(symbols, liveOn).run(from, to, true)
        assertEquals(true, asConfigured.chartFilter)
        assertEquals(
            setOf(free),
            asConfigured.result.trades
                .map { it.symbol }
                .toSet(),
        )
        val off = runner(symbols, liveOn).run(from, to, true, chartFilter = false)
        assertEquals(false, off.chartFilter)
        assertEquals(
            setOf(crowded, free),
            off.result.trades
                .map { it.symbol }
                .toSet(),
        )
        // 거름망은 판정 경로에만 걸린다. 판정 경로를 끈 실행에서 켜 달라고 하면 조용히 넘어가지 않고 거절한다.
        val e =
            assertFailsWith<BacktestRequestInvalid> {
                runner(listOf(up, down, flat)).run(from, to, true, entryPaths = listOf("entry.rebound"), chartFilter = true)
            }
        assertTrue(BacktestRunner.CHART_FILTER_NEEDS_JUDGMENT_PATH in e.message!!, "got ${e.message}")
    }
}
