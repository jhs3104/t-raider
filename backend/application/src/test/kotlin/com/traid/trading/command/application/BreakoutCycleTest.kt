package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BreakoutCycleTest {
    private val hynix = Symbol("000660")
    private val naver = Symbol("035420")
    private val kakao = Symbol("035720")
    private val lg = Symbol("051910")

    private fun rules(
        breakout: BreakoutRule = BreakoutRule(enabled = true),
        policy: ExitPolicy = ExitPolicy.LEVEL,
        selection: SelectionOptions = SelectionOptions(),
    ) = RuleSet(
        version = "v2",
        primaryModel = "jev",
        scope = TradingScope.INDEX_MEMBERS,
        entry = EntryRule(exitPolicy = policy),
        breakout = breakout.copy(exitPolicy = policy),
        selection = selection,
    )

    private fun rig(r: RuleSet = rules()) = Rig(rules = r).also { it.watch.clear() }

    private fun Rig.setMembers(symbols: List<Symbol>) {
        members =
            IndexMembership(
                listOf(
                    IndexMemberSet(
                        "KOSPI200",
                        Market.KR,
                        clock.now.minus(Duration.ofDays(1)),
                        null,
                        symbols.mapIndexed { i, s -> IndexMember("KOSPI200", Market.KR, s, "n${s.value}", 100.0 - i) },
                    ),
                ),
            )
    }

    private fun candle(
        date: LocalDate,
        high: Double = 101.0,
        low: Double = 99.0,
        close: Double = 100.0,
        volume: Double = 1000.0,
    ) = DailyCandle(
        date,
        BigDecimal.valueOf(close),
        BigDecimal.valueOf(high),
        BigDecimal.valueOf(low),
        BigDecimal.valueOf(close),
        BigDecimal.valueOf(volume),
    )

    private fun breakoutSeries(
        end: LocalDate,
        lastClose: Double = 112.0,
        lastVolume: Double = 3000.0,
    ): List<DailyCandle> {
        val days = (0 until 40).map { end.minusDays((39 - it).toLong()) }
        val spikes = mapOf(10 to 110.0, 20 to 110.3)
        return days.mapIndexed { i, d ->
            when {
                i == 39 -> candle(d, high = lastClose + 0.5, low = 100.5, close = lastClose, volume = lastVolume)
                else -> spikes[i]?.let { candle(d, high = it) } ?: candle(d)
            }
        }
    }

    private fun flatSeries(end: LocalDate): List<DailyCandle> = (0 until 40).map { candle(end.minusDays((39 - it).toLong())) }

    private val wed = LocalDate.of(2026, 11, 18)
    private val thu = LocalDate.of(2026, 11, 19)

    private val Rig.entries get() = store.orders.all().filter { it.kind == OrderKind.ENTRY }
    private val Rig.protective get() = store.orders.all().filter { it.kind == OrderKind.PROTECTIVE }

    private fun Rig.breakoutScene() {
        setMembers(listOf(SAMSUNG, hynix, naver))
        quotes.candles[SAMSUNG] = breakoutSeries(wed)
        quotes.candles[hynix] = flatSeries(wed)
        quotes.candles[naver] = flatSeries(wed)
        price("112")
        quotes.closes[SAMSUNG] = (0 until 20).map { DailyClose(wed.minusDays((19 - it).toLong()), BigDecimal("100")) }
    }

    @Test
    fun `a breakout becomes an entry with its path and inputs and a level based protective stop`() {
        val rig = rig()
        rig.breakoutScene()
        rig.cycle.run()
        assertTrue(rig.entries.isEmpty(), "the scan runs at the end of a cycle; exits and protection never wait for it")
        val second = rig.cycle.run()
        val entry = rig.entries.single()
        assertEquals("entry.breakout", entry.ruleId)
        assertEquals("SENT", second.intents.single().outcome)
        val v = entry.inputSnapshot.values
        assertEquals("breakout", v["path"])
        assertEquals("RESISTANCE", v["breakoutKind"])
        assertEquals("2", v["touches"])
        assertEquals("breakout:005930:2026-11-18", v["hitId"])
        assertEquals("LEVEL", v["exitPolicy"])
        assertEquals("108", v["stopPrice"]) // 지지선 110.15 - 0.5 x ATR 2.75 = 108.775 -> 108
        assertEquals("123", v["targetPrice"])
        assertEquals(emptyList(), entry.inputSnapshot.judgmentIds)
        // 위험 4원(112 - 108)으로 위험 예산 15,000원을 나눈 수량(종목당 한도로는 4,464주).
        assertEquals(3750, entry.quantity)

        rig.cycle.run()
        val position = assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(ExitPolicy.LEVEL, position.exitPolicy)
        assertEquals(BigDecimal("108"), position.stopPrice)
        assertEquals(BigDecimal("123"), position.targetPrice)
        assertEquals(10, position.maxHoldingTradingDays)
        assertEquals(BigDecimal("108"), rig.protective.single().limitPrice)
    }

    @Test
    fun `the same hit is not bought again after the position is gone`() {
        val rig = rig()
        rig.breakoutScene()
        repeat(3) { rig.cycle.run() }
        assertEquals(1, rig.entries.size)
        rig.store.positions.delete(PaperBook.RULES, SAMSUNG)
        rig.broker.cancel(rig.protective.single().id)
        repeat(3) { rig.cycle.run() }
        assertEquals(1, rig.entries.size)
        val portfolio = rig.portfolios.load(PaperBook.RULES, rig.clock.now)
        assertEquals(setOf("breakout:005930:2026-11-18"), portfolio.usedBreakoutHitIds)
        assertTrue(portfolio.usedJudgmentIds.none { it.startsWith("breakout:") })
        val breakout =
            assertNotNull(
                rig.store.status
                    .find()
                    ?.selection,
            ).paths.first { it.id == "entry.breakout" }
        assertEquals(1, breakout.rejections["breakout_already_used"])
        assertNull(breakout.rejections["judgment_already_used"])
    }

    @Test
    fun `the status shows both paths with their own counts and the scan state`() {
        val rig = rig()
        rig.breakoutScene()
        rig.cycle.run()
        val report = rig.cycle.run()
        val paths = assertNotNull(report.selection).paths
        val judgment = paths.first { it.id == "entry.judgment_sma" }
        val breakout = paths.first { it.id == "entry.breakout" }
        assertTrue(judgment.enabled)
        assertEquals(0, judgment.entered)
        assertEquals(1, breakout.candidates)
        assertEquals(1, breakout.entered)
        val scan = breakout.scans.single()
        assertEquals(Market.KR, scan.market)
        assertEquals(wed, scan.barDate)
        assertTrue(scan.finished)
        assertEquals(3, scan.total)
        assertEquals(1, scan.hits)
        assertEquals(2, scan.rejections["no_breakout"])
    }

    @Test
    fun `each path can be switched off`() {
        val noBreakout = rig(rules(breakout = BreakoutRule(enabled = false)))
        noBreakout.breakoutScene()
        repeat(3) { noBreakout.cycle.run() }
        assertTrue(noBreakout.entries.isEmpty())
        assertTrue(noBreakout.quotes.candleCalls.isEmpty(), "a switched-off path fetches nothing")

        val noJudgment = rig(rules().copy(entry = rules().entry.copy(enabled = false)))
        noJudgment.breakoutScene()
        noJudgment.judge()
        repeat(3) { noJudgment.cycle.run() }
        assertEquals(listOf("entry.breakout"), noJudgment.entries.map { it.ruleId })
    }

    @Test
    fun `in one run a judgment entry gets fixed exits and a breakout entry gets level exits`() {
        val base = rules()
        val rig =
            rig(
                base.copy(
                    entry = base.entry.copy(exitPolicy = ExitPolicy.FIXED),
                    breakout = base.breakout.copy(exitPolicy = ExitPolicy.LEVEL),
                ),
            )
        rig.setMembers(listOf(SAMSUNG, hynix, naver))
        rig.quotes.candles[SAMSUNG] = flatSeries(wed)
        rig.quotes.candles[hynix] = breakoutSeries(wed)
        rig.quotes.candles[naver] = flatSeries(wed)
        val closes = (0 until 20).map { DailyClose(wed.minusDays((19 - it).toLong()), BigDecimal("100")) }
        rig.quotes.closes[hynix] = closes
        rig.quotes.closes[SAMSUNG] = closes.dropLast(1) + DailyClose(wed, BigDecimal("105"))
        rig.price("106")
        rig.price("112", hynix)
        rig.judge()
        repeat(4) { rig.cycle.run() }
        val judged = assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        val broke = assertNotNull(rig.store.positions.find(PaperBook.RULES, hynix))
        assertEquals(listOf("entry.judgment_sma", "entry.breakout"), rig.entries.sortedBy { it.createdAt }.map { it.ruleId })
        assertEquals(ExitPolicy.FIXED, judged.exitPolicy)
        assertNull(judged.stopPrice)
        assertEquals(ExitPolicy.LEVEL, broke.exitPolicy)
        assertNotNull(broke.stopPrice)
        assertTrue(rig.protective.any { it.ruleId == "protective.stop_loss" && it.symbol == SAMSUNG })
        assertTrue(rig.protective.any { it.ruleId == "protective.level_stop" && it.symbol == hynix })
    }

    @Test
    fun `no entry is sent while entries are paused`() {
        val rig = rig()
        rig.breakoutScene()
        rig.cycle.run()
        rig.killed = true
        rig.pauseOnly = true
        rig.cycle.run()
        assertTrue(rig.entries.isEmpty())
    }

    @Test
    fun `the scan runs once per market per day and the next session uses the cached candidates`() {
        val rig = rig()
        rig.breakoutScene()
        repeat(6) { rig.cycle.run() }
        assertEquals(listOf(SAMSUNG, hynix, naver), rig.quotes.candleCalls)
        rig.clock.now = Instant.parse("2026-11-19T07:00:00Z") // 목 16:00 KST, 장 마감 뒤
        rig.cycle.run()
        assertEquals(6, rig.quotes.candleCalls.size)
        rig.cycle.run()
        assertEquals(6, rig.quotes.candleCalls.size)
    }

    @Test
    fun `the scan is bounded by the per market maximum taken by weight and by the batch per cycle`() {
        val rig = rig(rules(breakout = BreakoutRule(enabled = true, scanMaxPerMarket = 3, scanBatchPerCycle = 2)))
        rig.setMembers(listOf(SAMSUNG, hynix, naver, kakao, lg))
        listOf(SAMSUNG, hynix, naver, kakao, lg).forEach { rig.quotes.candles[it] = flatSeries(wed) }
        rig.cycle.run()
        assertEquals(listOf(SAMSUNG, hynix), rig.quotes.candleCalls, "two symbols per cycle")
        rig.cycle.run()
        assertEquals(listOf(SAMSUNG, hynix, naver), rig.quotes.candleCalls, "only the top three by weight")
        repeat(4) { rig.cycle.run() }
        assertEquals(3, rig.quotes.candleCalls.size)
    }

    @Test
    fun `the scan comes after exits and protective orders in a cycle`() {
        val rig = rig(rules(policy = ExitPolicy.FIXED, breakout = BreakoutRule(enabled = true, scanBatchPerCycle = 1)))
        rig.setMembers(listOf(SAMSUNG, hynix, naver))
        listOf(SAMSUNG, hynix, naver).forEach { rig.quotes.candles[it] = flatSeries(wed) }
        days(rig)
        rig.price("106")
        rig.judge()
        rig.cycle.run()
        rig.cycle.run()
        assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(2, rig.quotes.candleCalls.size)
        rig.clock.now = rig.clock.now.plusSeconds(120)
        rig.judge("j2", JudgmentDirection.NEGATIVE, at = rig.clock.now.minusSeconds(30))
        var submitsAtFetch = -1
        rig.quotes.onCandles = { if (submitsAtFetch < 0) submitsAtFetch = rig.broker.submits.size }
        val before = rig.broker.submits.size
        rig.cycle.run()
        assertEquals(3, rig.quotes.candleCalls.size, "the scan went on in this cycle")
        assertEquals(before + 1, submitsAtFetch, "the exit order was sent before the scan fetched anything")
        assertEquals(
            "exit.negative_judgment",
            rig.store.orders
                .all()
                .last { it.kind == OrderKind.EXIT }
                .ruleId,
        )
    }

    private fun days(rig: Rig) {
        val d = (0 until 20).map { DailyClose(wed.minusDays((19 - it).toLong()), if (it == 19) BigDecimal("105") else BigDecimal("100")) }
        rig.quotes.closes[SAMSUNG] = d
    }

    @Test
    fun `a failing candle fetch does not stop the cycle`() {
        val rig = rig()
        rig.breakoutScene()
        rig.quotes.candlesFail = true
        val report = rig.cycle.run()
        assertEquals(KillLevel.NONE, report.killLevel)
        val scan =
            assertNotNull(report.selection)
                .paths
                .first { it.id == "entry.breakout" }
                .scans
                .single()
        assertEquals(3, scan.rejections["scan_error"])
        assertTrue(rig.entries.isEmpty())
    }

    @Test
    fun `a forming bar is never used and a bar that has completed is`() {
        val rig = rig()
        rig.setMembers(listOf(SAMSUNG))
        rig.quotes.candles[SAMSUNG] = breakoutSeries(thu)
        rig.quotes.leakFormingBar = true
        rig.price("112")
        repeat(3) { rig.cycle.run() } // 목 10:00 KST, 장중
        assertTrue(rig.entries.isEmpty(), "today's forming bar must not produce a hit")
        assertEquals(
            0,
            assertNotNull(
                rig.store.status
                    .find()
                    ?.selection,
            ).paths.first { it.id == "entry.breakout" }.scans.single().hits,
        )

        rig.clock.now = Instant.parse("2026-11-19T07:00:00Z") // 목 16:00 KST: 오늘 봉이 완결됐다
        rig.cycle.run()
        val hits =
            assertNotNull(
                rig.store.status
                    .find()
                    ?.selection,
            ).paths.first { it.id == "entry.breakout" }.scans.single().hits
        assertEquals(1, hits)
    }

    private fun Rig.heldNextDay() {
        breakoutScene()
        repeat(3) { cycle.run() }
        assertNotNull(store.positions.find(PaperBook.RULES, SAMSUNG))
        clock.now = Instant.parse("2026-11-20T01:00:00Z")
        // 11/19 종가 120: 진입가 112 + 1 x ATR 2.75 = 114.75를 넘어 추적 시작, 손절은 120 - 2 x 2.75 = 114.5 -> 114.
        quotes.closes[SAMSUNG] =
            (0 until 20).map { DailyClose(thu.minusDays((19 - it).toLong()), if (it == 19) BigDecimal("120") else BigDecimal("100")) }
        price("121")
    }

    @Test
    fun `a raised stop replaces the protective order and the new one is placed before the old one is cancelled`() {
        val rig = rig()
        rig.heldNextDay()
        val old = rig.protective.single()
        val report = rig.cycle.run()
        assertEquals(listOf("005930"), report.raisedStops)
        val position = assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(BigDecimal("114.00").setScale(0), position.stopPrice!!.setScale(0))
        assertTrue(position.trailing)
        assertEquals(BigDecimal("120"), position.highestClose)
        val live = rig.protective.filter { it.status == OrderStatus.SUBMITTED }
        assertEquals(1, live.size)
        assertEquals(0, BigDecimal("114").compareTo(live.single().limitPrice))
        assertEquals(
            OrderStatus.CANCELLED,
            rig.store.orders
                .find(old.id)!!
                .status,
        )
        val events = rig.broker.events
        val placed = events.indexOfLast { it.startsWith("submit:PROTECTIVE:114") }
        val cancelled = events.indexOfLast { it == "cancel:${old.id.value}" }
        assertTrue(placed in 0 until cancelled, "new protective order first, then cancel the old one: $events")
        val again = rig.cycle.run()
        assertTrue(again.raisedStops.isEmpty())
        assertEquals(1, rig.protective.count { it.status == OrderStatus.SUBMITTED })
    }

    @Test
    fun `if the new protective order fails the old one stays and the next cycle retries`() {
        val rig = rig()
        rig.heldNextDay()
        val old = rig.protective.single()
        rig.broker.mode = SpyMode.REJECT
        rig.cycle.run()
        assertEquals(
            OrderStatus.SUBMITTED,
            rig.store.orders
                .find(old.id)!!
                .status,
            "the old protective order must stay live",
        )
        assertFalse(rig.broker.cancels.contains(old.id))
        assertEquals(
            BigDecimal("114"),
            rig.store.positions
                .find(PaperBook.RULES, SAMSUNG)!!
                .stopPrice!!
                .setScale(0),
        )
        rig.broker.mode = SpyMode.NORMAL
        rig.cycle.run()
        assertEquals(
            OrderStatus.CANCELLED,
            rig.store.orders
                .find(old.id)!!
                .status,
        )
        assertEquals(0, BigDecimal("114").compareTo(rig.protective.single { it.status == OrderStatus.SUBMITTED }.limitPrice))
    }

    @Test
    fun `the stop never moves down when the price falls back`() {
        val rig = rig()
        rig.heldNextDay()
        rig.cycle.run()
        val raised =
            rig.store.positions
                .find(PaperBook.RULES, SAMSUNG)!!
                .stopPrice!!
        rig.clock.now = Instant.parse("2026-11-23T01:00:00Z") // 월 10:00 KST
        rig.quotes.closes[SAMSUNG] = rig.quotes.closes[SAMSUNG]!! + DailyClose(LocalDate.of(2026, 11, 20), BigDecimal("116"))
        rig.price("118")
        val report = rig.cycle.run()
        assertTrue(report.raisedStops.isEmpty())
        assertEquals(
            raised,
            rig.store.positions
                .find(PaperBook.RULES, SAMSUNG)!!
                .stopPrice,
        )
    }

    @Test
    fun `an old position keeps the fixed policy and its protective order when level exits are switched on`() {
        val old = rig(rules(policy = ExitPolicy.FIXED, breakout = BreakoutRule(enabled = false)))
        old.setMembers(listOf(SAMSUNG))
        days(old)
        old.price("106")
        old.judge()
        old.cycle.run()
        old.cycle.run()
        val held = assertNotNull(old.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(ExitPolicy.FIXED, held.exitPolicy)
        val protective = old.protective.single()
        val next = rules()
        val cycle =
            RunTradingCycle(
                next,
                old.broker,
                old.gateway,
                old.fills,
                { KillSwitchState(KillLevel.NONE, null) },
                old.quotes,
                old.judgmentSource,
                { old.watch.toList() },
                old.calendar,
                old.store.orders,
                old.store.positions,
                old.portfolios,
                old.store.status,
                old.clock,
                EntryGate.OPEN,
                old.fxSettler,
                membership = { old.members },
                limits = old.limits,
            )
        old.quotes.candles[SAMSUNG] = flatSeries(wed)
        old.price("112")
        repeat(3) { cycle.run() }
        val still = assertNotNull(old.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(ExitPolicy.FIXED, still.exitPolicy)
        assertNull(still.stopPrice)
        assertEquals(protective.id, old.protective.single { it.status == OrderStatus.SUBMITTED }.id)
        assertFalse(old.broker.cancels.contains(protective.id), "an existing position is never re-planned")
        old.price("94")
        cycle.run()
        assertNull(old.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(
            "protective.stop_loss",
            old.store.trades
                .findAll(PaperBook.RULES)
                .single()
                .exitRuleId,
        )
    }

    @Test
    fun `when every symbol of a market comes back without the day's bar the scan is not finished and is retried later`() {
        val rig = rig()
        rig.setMembers(listOf(SAMSUNG, hynix))
        // 공급자가 수요일 봉까지만 갖고 있다(목요일 장 마감 뒤인데 아직 목요일 봉이 안 나왔다).
        rig.quotes.candles[SAMSUNG] = breakoutSeries(wed)
        rig.quotes.candles[hynix] = flatSeries(wed)
        rig.clock.now = Instant.parse("2026-11-19T07:00:00Z") // 목 16:00 KST, 마감 뒤
        rig.price("112")
        rig.cycle.run()
        val first =
            assertNotNull(
                rig.store.status
                    .find()
                    ?.selection,
            ).paths.first { it.id == "entry.breakout" }.scans.single()
        assertFalse(first.finished, "all stale: the day's scan must not count as finished")
        assertEquals(2, rig.quotes.candleCalls.size)
        // 재시도 간격 전에는 다시 부르지 않는다.
        rig.clock.now = rig.clock.now.plusSeconds(60)
        rig.cycle.run()
        assertEquals(2, rig.quotes.candleCalls.size)
        // 간격이 지나고 공급자가 목요일 봉을 내면 훑기가 끝난다.
        rig.quotes.candles[SAMSUNG] = breakoutSeries(thu)
        rig.quotes.candles[hynix] = flatSeries(thu)
        rig.clock.now = Instant.parse("2026-11-19T08:20:00Z") // 재시도 간격(70분, 일봉 캐시 1시간보다 길게)이 지난 뒤
        rig.cycle.run()
        val done =
            assertNotNull(
                rig.store.status
                    .find()
                    ?.selection,
            ).paths.first { it.id == "entry.breakout" }.scans.single()
        assertTrue(done.finished)
        assertEquals(1, done.hits)
        assertEquals(4, rig.quotes.candleCalls.size)
    }

    @Test
    fun `the retries are bounded and the scan is then finished with its stale count`() {
        val rig = rig()
        rig.setMembers(listOf(SAMSUNG))
        rig.quotes.candles[SAMSUNG] = flatSeries(wed)
        rig.clock.now = Instant.parse("2026-11-19T07:00:00Z")
        repeat(10) {
            rig.cycle.run()
            rig.clock.now = rig.clock.now.plusSeconds(31 * 60)
        }
        // 첫 훑기 + 재시도 3번 = 4번만 부른다.
        assertEquals(4, rig.quotes.candleCalls.size)
        val scan =
            assertNotNull(
                rig.store.status
                    .find()
                    ?.selection,
            ).paths.first { it.id == "entry.breakout" }.scans.single()
        assertTrue(scan.finished)
        assertEquals(1, scan.rejections["no_completed_bar"])
    }

    @Test
    fun `one failing position does not stop the other stops from being raised`() {
        val rig = rig()

        fun level(symbol: Symbol) =
            com.traid.trading.command.domain.entity.Position(
                PaperBook.RULES,
                symbol,
                Market.KR,
                3,
                BigDecimal("100"),
                BigDecimal.ZERO,
                Instant.parse("2026-11-18T01:00:00Z"),
                "entry.breakout",
                com.traid.trading.command.domain.vo
                    .OrderId("e-${symbol.value}"),
                exitPolicy = ExitPolicy.LEVEL,
                stopPrice = BigDecimal("95"),
                targetPrice = BigDecimal("130"),
                entryAtr = BigDecimal("2"),
                highestClose = BigDecimal("100"),
            )
        rig.store.positions.save(level(hynix))
        rig.store.positions.save(level(SAMSUNG))
        rig.quotes.closes[SAMSUNG] = listOf(DailyClose(wed, BigDecimal("110")))
        rig.quotes.closesFail += hynix // 종목 코드 순으로 hynix(000660)가 먼저 처리된다
        val report = rig.cycle.run()
        assertTrue(report.failures.any { it.startsWith("trail 000660") }, report.failures.toString())
        assertEquals(
            0,
            BigDecimal("106").compareTo(
                rig.store.positions
                    .find(PaperBook.RULES, SAMSUNG)!!
                    .stopPrice!!,
            ),
        )
        assertEquals(listOf("005930"), report.raisedStops)
    }

    @Test
    fun `extra live protective orders are cancelled and the highest stays`() {
        val rig = rig()
        rig.heldNextDay()
        rig.cycle.run() // 손절이 오르고 새 보호 주문(114)이 옛 주문(108)을 대신한다
        val live = rig.protective.single { it.status == OrderStatus.SUBMITTED }
        // 옛 주문 취소가 실패해서 낮은 보호 주문이 겹쳐 살아 있는 상황을 만든다.
        val held = rig.store.positions.find(PaperBook.RULES, SAMSUNG)!!
        val extra =
            rig.gateway.submit(
                com.traid.trading.command.domain.service.RuleEvaluatorService.protectiveOrder(
                    rig.rules,
                    held.copy(stopPrice = BigDecimal("100")),
                    BigDecimal("121"),
                    BigDecimal.ONE,
                    rig.clock.now,
                ),
            )
        val ghost = extra.order
        assertEquals(2, rig.protective.count { it.status == OrderStatus.SUBMITTED })
        rig.cycle.run()
        assertEquals(
            OrderStatus.CANCELLED,
            rig.store.orders
                .find(ghost.id)!!
                .status,
        )
        assertEquals(
            OrderStatus.SUBMITTED,
            rig.store.orders
                .find(live.id)!!
                .status,
        )
    }
}
