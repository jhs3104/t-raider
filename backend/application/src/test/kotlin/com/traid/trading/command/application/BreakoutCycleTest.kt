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

/** 돌파 경로(B), 하루 한 번 훑기, 지지선 손절 정책을 엔진 순환 전체로 시험한다(메모리 시험대, 실제 주문 없음). */
class BreakoutCycleTest {
    private val hynix = Symbol("000660")
    private val naver = Symbol("035420")
    private val kakao = Symbol("035720")
    private val lg = Symbol("051910")

    /** 두 경로가 같은 청산 정책을 따르는 규칙(경로마다 다른 경우는 따로 시험한다). */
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

    /** 코스피200 구성 종목. 앞에 있을수록 비중이 크다. */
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

    /**
     * [end]까지 40개 일봉. 100원 근처에서 거의 움직이지 않다가 두 번 110원 근처까지 올랐던 저항선을 마지막 봉이 거래량과 함께 넘는다
     * (domain의 BreakoutDetectorTest와 같은 모양이다).
     */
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

    /** 삼성전자에 돌파 신호가 있는 장면을 만든다. 훑기(순환 1) -> 진입(순환 2) -> 체결·보호 주문(순환 3). */
    private fun Rig.breakoutScene() {
        setMembers(listOf(SAMSUNG, hynix, naver))
        quotes.candles[SAMSUNG] = breakoutSeries(wed)
        quotes.candles[hynix] = flatSeries(wed)
        quotes.candles[naver] = flatSeries(wed)
        price("112")
        quotes.closes[SAMSUNG] = (0 until 20).map { DailyClose(wed.minusDays((19 - it).toLong()), BigDecimal("100")) }
    }

    // 진입

    @Test
    fun `a breakout becomes an entry with its path and inputs and a level based protective stop`() {
        val rig = rig()
        rig.breakoutScene()
        rig.cycle.run() // 훑는다. 신호는 다음 순환부터 쓴다.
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
        assertEquals("123", v["targetPrice"]) // 위에 저항선이 없어 +10%
        assertEquals(emptyList(), entry.inputSnapshot.judgmentIds)
        // 위험 4원(112 - 108)으로 위험 예산 15,000원을 나눈 수량(종목당 한도로는 4,464주).
        assertEquals(3750, entry.quantity)

        rig.cycle.run() // 체결과 보호 주문
        val position = assertNotNull(rig.store.positions.find(SAMSUNG))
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
        // 포지션이 닫혀도 같은 신호(같은 완결 일봉)로 다시 사지 않는다.
        rig.store.positions.delete(SAMSUNG)
        rig.broker.cancel(rig.protective.single().id)
        repeat(3) { rig.cycle.run() }
        assertEquals(1, rig.entries.size)
        // 돌파 신호 ID는 판정 ID 집합이 아니라 돌파 신호 집합에 있고, 탈락 사유도 따로 센다.
        val portfolio = rig.portfolios.load(rig.clock.now)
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
        // 신호를 못 낸 두 종목은 사유와 함께 센다(평평한 일봉이라 돌파가 없다).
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
        // 운영 모양: 판정 경로는 고정 청산, 돌파 경로는 지지선 청산.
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
        val judged = assertNotNull(rig.store.positions.find(SAMSUNG))
        val broke = assertNotNull(rig.store.positions.find(hynix))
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

    // 하루 한 번 훑기

    @Test
    fun `the scan runs once per market per day and the next session uses the cached candidates`() {
        val rig = rig()
        rig.breakoutScene()
        repeat(6) { rig.cycle.run() }
        // 종목마다 한 번씩만 일봉을 받았다(순환마다 받지 않는다).
        assertEquals(listOf(SAMSUNG, hynix, naver), rig.quotes.candleCalls)
        // 다음 날 장이 끝난 뒤에는 새 완결 일봉이 생겼으므로 다시 훑는다.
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
        // 한 순환에 세 종목 중 하나씩만 훑게 해서, 청산이 필요한 순환에도 훑기가 아직 남아 있게 한다.
        val rig = rig(rules(policy = ExitPolicy.FIXED, breakout = BreakoutRule(enabled = true, scanBatchPerCycle = 1)))
        rig.setMembers(listOf(SAMSUNG, hynix, naver))
        listOf(SAMSUNG, hynix, naver).forEach { rig.quotes.candles[it] = flatSeries(wed) }
        days(rig)
        rig.price("106")
        rig.judge()
        rig.cycle.run()
        rig.cycle.run()
        assertNotNull(rig.store.positions.find(SAMSUNG))
        assertEquals(2, rig.quotes.candleCalls.size)
        // 악재 판정이 나와서 청산해야 하는 순환. 일봉을 처음 받는 순간에 청산 주문은 이미 나가 있어야 한다.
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
        // 수요일까지는 평범하고, 목요일(오늘) 봉이 돌파 모양이다. 공급자는 진행 중인 봉까지 내준다.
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

    // 보호 주문 바꾸기와 추적 손절

    /** 신호 진입이 체결되어 LEVEL 보유 종목과 보호 주문(108)이 있고, 다음 날(11/20 10:00 KST)이 된 장면. */
    private fun Rig.heldNextDay() {
        breakoutScene()
        repeat(3) { cycle.run() }
        assertNotNull(store.positions.find(SAMSUNG))
        clock.now = Instant.parse("2026-11-20T01:00:00Z")
        // 11/19 종가가 120이었다: 진입가 112 + 1 x ATR 2.75 = 114.75를 넘었으니 추적이 시작되고 손절은 120 - 2 x 2.75 = 114.5 -> 114.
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
        val position = assertNotNull(rig.store.positions.find(SAMSUNG))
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
        // 새 주문을 먼저 내고 그다음에 옛 주문을 취소했다: 보호가 끊기는 순간이 없다.
        val events = rig.broker.events
        val placed = events.indexOfLast { it.startsWith("submit:PROTECTIVE:114") }
        val cancelled = events.indexOfLast { it == "cancel:${old.id.value}" }
        assertTrue(placed in 0 until cancelled, "new protective order first, then cancel the old one: $events")
        // 한 번 올린 뒤에는 같은 일봉으로 다시 올리지 않는다.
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
                .find(SAMSUNG)!!
                .stopPrice!!
                .setScale(0),
        )
        // 증권사가 다시 받으면 다음 순환이 같은 일을 마친다.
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
                .find(SAMSUNG)!!
                .stopPrice!!
        // 다음 날 종가가 되돌아와도(최고 종가는 120) 손절은 그대로다.
        rig.clock.now = Instant.parse("2026-11-23T01:00:00Z") // 월 10:00 KST
        rig.quotes.closes[SAMSUNG] = rig.quotes.closes[SAMSUNG]!! + DailyClose(LocalDate.of(2026, 11, 20), BigDecimal("116"))
        rig.price("118")
        val report = rig.cycle.run()
        assertTrue(report.raisedStops.isEmpty())
        assertEquals(
            raised,
            rig.store.positions
                .find(SAMSUNG)!!
                .stopPrice,
        )
    }

    @Test
    fun `an old position keeps the fixed policy and its protective order when level exits are switched on`() {
        // 옛 규칙(레벨 청산 꺼짐)으로 연 보유 종목.
        val old = rig(rules(policy = ExitPolicy.FIXED, breakout = BreakoutRule(enabled = false)))
        old.setMembers(listOf(SAMSUNG))
        days(old)
        old.price("106")
        old.judge()
        old.cycle.run()
        old.cycle.run()
        val held = assertNotNull(old.store.positions.find(SAMSUNG))
        assertEquals(ExitPolicy.FIXED, held.exitPolicy)
        val protective = old.protective.single()
        // 같은 저장소에 새 규칙(레벨 청산 켜짐, 돌파 켜짐)으로 엔진을 다시 올린다.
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
        val still = assertNotNull(old.store.positions.find(SAMSUNG))
        assertEquals(ExitPolicy.FIXED, still.exitPolicy)
        assertNull(still.stopPrice)
        assertEquals(protective.id, old.protective.single { it.status == OrderStatus.SUBMITTED }.id)
        assertFalse(old.broker.cancels.contains(protective.id), "an existing position is never re-planned")
        // 손절 선(옛 -5%)이 그대로 쓰인다: 94에서 옛 보호 주문이 체결된다.
        old.price("94")
        cycle.run()
        assertNull(old.store.positions.find(SAMSUNG))
        assertEquals(
            "protective.stop_loss",
            old.store.trades
                .findAll()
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
                    .find(SAMSUNG)!!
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
        val held = rig.store.positions.find(SAMSUNG)!!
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
