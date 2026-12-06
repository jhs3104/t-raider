package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.BreakoutKind
import com.traid.trading.command.domain.vo.ChartSignal
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PricePoint
import com.traid.trading.command.domain.vo.PricingOptions
import com.traid.trading.command.domain.vo.PullbackHit
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SignalOutcome
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SignalOutcomeServiceTest {
    private val rules = RuleSet(version = "t", primaryModel = "jev")
    private val signalDay = LocalDate.of(2026, 11, 2)

    private fun bd(v: Int) = BigDecimal(v)

    private fun breakout(
        market: Market = Market.KR,
        levels: List<Double> = listOf(9_500.0, 11_000.0),
        day: LocalDate = signalDay,
    ) = ChartSignal.Breakout(
        BreakoutHit(
            symbol = Symbol("005930"),
            market = market,
            name = "n",
            barDate = day,
            kind = BreakoutKind.RESISTANCE,
            levelPrice = 9_800.0,
            touches = 2,
            close = 9_950.0,
            atr = 200.0,
            volumeRatio = 2.0,
            sma = 9_500.0,
            levels = levels,
        ),
    )

    /** 손절 9,400(지지선 9,500 - ATR 0.5배), 목표 11,000. */
    private fun after(vararg openClose: Pair<Int, Int>): List<DailyCandle> {
        var day = signalDay
        return openClose.map { (open, close) ->
            day = day.plusDays(1)
            while (day.dayOfWeek.value > 5) day = day.plusDays(1)
            DailyCandle(day, bd(open), bd(maxOf(open, close)), bd(minOf(open, close)), bd(close), bd(1000))
        }
    }

    @Test
    fun `buys at the next open and sells at the close that reaches the target`() {
        val bars = after(10_000 to 10_100, 10_200 to 10_300, 10_400 to 11_050)
        val out = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(rules, breakout(), bars))
        assertEquals(bars[0].date, out.entryDate)
        assertEquals(bd(10_000), out.entryPrice)
        assertEquals(bd(9_400), out.plan.stop)
        assertEquals(bd(11_000), out.plan.target)
        assertEquals(bars[2].date, out.exitDate)
        assertEquals(PricePoint.CLOSE, out.exitPoint)
        assertEquals(bd(11_050), out.exitPrice)
        assertEquals(RuleEvaluatorService.LEVEL_TARGET, out.exitRuleId)
        assertEquals(2, out.heldTradingDays)
        assertEquals(0, BigDecimal("10.5").compareTo(out.grossReturnPct))
        assertEquals(0, BigDecimal("10.2").compareTo(out.netReturnPct), "round-trip cost 0.3% for KR")
    }

    @Test
    fun `a gap under the stop sells at that open`() {
        val bars = after(10_000 to 9_900, 9_300 to 9_500)
        val out = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(rules, breakout(), bars))
        assertEquals(PricePoint.OPEN, out.exitPoint)
        assertEquals(bd(9_300), out.exitPrice)
        assertEquals(RuleEvaluatorService.LEVEL_STOP, out.exitRuleId)
        assertEquals(0, BigDecimal("-7.3").compareTo(out.netReturnPct))
    }

    @Test
    fun `the trailing stop rises with closes up to the day before and only then fires`() {
        // 2일째 시가: 최고 종가 10,500 >= 10,000 + ATR -> 추적 시작, 손절 10,100. 3일째 시가: 최고 10,800 -> 손절 10,400.
        val bars = after(10_000 to 10_500, 10_600 to 10_800, 10_700 to 10_300)
        val out = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(rules, breakout(), bars))
        assertEquals(RuleEvaluatorService.TRAILING_STOP, out.exitRuleId)
        assertEquals(bars[2].date, out.exitDate)
        assertEquals(PricePoint.CLOSE, out.exitPoint)
        assertEquals(bd(10_300), out.exitPrice)
        assertEquals(bd(9_400), out.plan.stop, "the plan keeps the initial stop")
    }

    @Test
    fun `the maximum holding sells at the open of the tenth trading day after entry`() {
        val bars = after(*Array(12) { 10_000 to 10_050 })
        val out = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(rules, breakout(), bars))
        assertEquals(RuleEvaluatorService.MAX_HOLDING, out.exitRuleId)
        assertEquals(bars[10].date, out.exitDate)
        assertEquals(PricePoint.OPEN, out.exitPoint)
        assertEquals(10, out.heldTradingDays)
    }

    @Test
    fun `a trade still open when the bars run out is unfinished`() {
        assertEquals(SignalOutcome.Unfinished, SignalOutcomeService.follow(rules, breakout(), after(10_000 to 10_050, 10_050 to 10_060)))
        assertEquals(SignalOutcome.Unfinished, SignalOutcomeService.follow(rules, breakout(), emptyList()))
    }

    @Test
    fun `the plan is made at the order price like the engine and a breakout without room is not bought`() {
        val noRoom = SignalOutcomeService.follow(rules, breakout(), after(10_900 to 10_950))
        assertEquals(SignalOutcome.NotEntered(Rejection.NO_ROOM), noRoom)

        val offset = rules.copy(pricing = PricingOptions(buyOffsetPct = BigDecimal("1")))
        val roomy = breakout(levels = listOf(9_500.0, 12_000.0))
        val out = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(offset, roomy, after(10_000 to 10_100, 9_000 to 9_000)))
        assertEquals(bd(10_100), out.plan.entry, "the plan uses the limit price")
        assertEquals(bd(10_000), out.entryPrice, "the fill is the open")
        assertEquals(LevelPlannerService.breakoutPlan(rules.levelExits, rules.breakout, roomy.hit, bd(10_100)), out.plan)
    }

    @Test
    fun `a rebound keeps its stop under the swing low and is not bought at or below it`() {
        val hit =
            ReboundHit(
                symbol = Symbol("000660"),
                market = Market.KR,
                name = "n",
                barDate = signalDay,
                close = 7_300.0,
                atr = 150.0,
                sma = 7_150.0,
                peakClose = 10_000.0,
                troughClose = 7_000.0,
                swingLow = 6_900.0,
                levels = listOf(6_000.0, 7_200.0, 8_000.0),
            )
        val signal = ChartSignal.Rebound(hit)
        assertEquals(
            SignalOutcome.NotEntered(Rejection.BELOW_REBOUND_LOW),
            SignalOutcomeService.follow(rules, signal, after(6_900 to 7_000)),
        )
        val out = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(rules, signal, after(7_300 to 7_400, 6_700 to 6_800)))
        assertTrue(out.plan.stop < bd(6_900), "got ${out.plan.stop}")
        assertEquals(bd(8_000), out.plan.target)
        assertEquals(RuleEvaluatorService.LEVEL_STOP, out.exitRuleId)
        assertEquals(PricePoint.OPEN, out.exitPoint)
    }

    @Test
    fun `us signals pay the us round-trip cost`() {
        val bars = after(10_000 to 10_100, 10_200 to 10_300, 10_400 to 11_050)
        val out = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(rules, breakout(Market.US), bars))
        assertEquals(0, BigDecimal("10.0").compareTo(out.netReturnPct))
    }

    @Test
    fun `the benchmark holds every member with both prices equally weighted`() {
        val d1 = LocalDate.of(2026, 11, 3)
        val d2 = LocalDate.of(2026, 11, 5)

        fun c(
            d: LocalDate,
            open: Int,
            close: Int,
        ) = DailyCandle(d, bd(open), bd(maxOf(open, close)), bd(minOf(open, close)), bd(close), bd(1))
        val members =
            listOf(
                mapOf(d1 to c(d1, 100, 105), d2 to c(d2, 108, 110)),
                mapOf(d1 to c(d1, 200, 190), d2 to c(d2, 190, 190)),
                mapOf(d2 to c(d2, 50, 60)),
            )
        assertEquals(0, BigDecimal("2.5").compareTo(SignalOutcomeService.equalWeightReturnPct(members, d1, d2, PricePoint.CLOSE)))
        assertEquals(0, BigDecimal("1.5").compareTo(SignalOutcomeService.equalWeightReturnPct(members, d1, d2, PricePoint.OPEN)))
        assertNull(SignalOutcomeService.equalWeightReturnPct(members.takeLast(1), d1, d2, PricePoint.CLOSE))
    }

    /** 신호 봉부터 평평한 일봉 40개. 진입하면 최대 보유(10거래일) 날 시가에 판다. */
    private val flat: List<DailyCandle> =
        generateSequence(signalDay) { it.plusDays(1) }
            .filter { it.dayOfWeek.value <= 5 }
            .take(40)
            .map { DailyCandle(it, bd(10_000), bd(10_100), bd(9_900), bd(10_000), bd(1000)) }
            .toList()

    private val room = listOf(9_500.0, 11_500.0)

    @Test
    fun `signals of one symbol and kind are scored one trade at a time`() {
        val noRoom = listOf(9_500.0, 10_100.0)
        val at = mapOf(0 to room, 1 to room, 11 to room, 12 to room, 25 to noRoom, 26 to room, 36 to room, 38 to room, 39 to room)
        val signals = at.map { (i, levels) -> breakout(levels = levels, day = flat[i].date) }.shuffled()
        val out = SignalOutcomeService.followInTurn(rules, signals, flat).associate { it.first.barDate to it.second }

        fun on(i: Int) = out.getValue(flat[i].date)
        assertEquals(flat[11].date, assertIs<SignalOutcome.Closed>(on(0)).exitDate)
        assertEquals(SignalOutcome.Overlapping, on(1), "the next day while the first trade is held")
        assertEquals(SignalOutcome.Overlapping, on(11), "the exit day itself")
        assertEquals(flat[23].date, assertIs<SignalOutcome.Closed>(on(12)).exitDate, "the day after the exit is scored")
        assertEquals(SignalOutcome.NotEntered(Rejection.NO_ROOM), on(25))
        assertIs<SignalOutcome.Closed>(on(26), "a signal that was not bought does not block the next day")
        assertEquals(SignalOutcome.Overlapping, on(36))
        assertEquals(SignalOutcome.Unfinished, on(38))
        assertEquals(SignalOutcome.Overlapping, on(39), "an unfinished trade blocks until the end")
        assertEquals(at.keys.map { flat[it].date }, SignalOutcomeService.followInTurn(rules, signals, flat).map { it.first.barDate })
    }

    @Test
    fun `one call takes one symbol and one kind and a not-entered reason is a rejection`() {
        val rebound =
            ChartSignal.Rebound(
                ReboundHit(Symbol("005930"), Market.KR, "n", flat[1].date, 10_000.0, 200.0, 9_900.0, 12_000.0, 9_000.0, 9_500.0, room),
            )
        assertFailsWith<IllegalArgumentException> {
            SignalOutcomeService.followInTurn(rules, listOf(breakout(levels = room), rebound), flat)
        }
        assertFailsWith<IllegalArgumentException> { SignalOutcome.NotEntered("overlapping") }
    }

    @Test
    fun `exits use the engine's order of stop, judgment and opinion, target, then maximum holding`() {
        val position =
            com.traid.trading.command.domain.entity.Position(
                PaperBook.RULES,
                Symbol("005930"),
                Market.KR,
                1,
                bd(10_000),
                BigDecimal.ZERO,
                java.time.Instant.EPOCH,
                rules.breakout.id,
                com.traid.trading.command.domain.vo
                    .OrderId("x"),
                exitPolicy = com.traid.trading.command.domain.vo.ExitPolicy.LEVEL,
                stopPrice = bd(9_400),
                targetPrice = bd(11_500),
                maxHoldingTradingDays = 10,
            )

        fun fired(
            price: Int,
            between: List<String> = emptyList(),
        ) = RuleEvaluatorService.firedExitRules(rules, position, bd(price), heldDays = 10, between = between)
        assertEquals(listOf(RuleEvaluatorService.LEVEL_STOP, RuleEvaluatorService.MAX_HOLDING), fired(9_400))
        assertEquals(listOf(RuleEvaluatorService.LEVEL_TARGET, RuleEvaluatorService.MAX_HOLDING), fired(11_500))
        assertEquals(
            listOf(RuleEvaluatorService.LEVEL_STOP, RuleEvaluatorService.NEGATIVE_JUDGMENT, RuleEvaluatorService.MAX_HOLDING),
            fired(9_400, listOf(RuleEvaluatorService.NEGATIVE_JUDGMENT)),
        )
        val out = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(rules, breakout(levels = room), flat.drop(1)))
        assertEquals(RuleEvaluatorService.MAX_HOLDING, out.exitRuleId)
    }

    private fun pullback(levels: List<Double> = listOf(11_500.0)) =
        ChartSignal.Pullback(
            PullbackHit(
                symbol = Symbol("005930"),
                market = Market.KR,
                name = "n",
                barDate = signalDay,
                close = 9_950.0,
                atr = 200.0,
                trendSma = 9_000.0,
                pullbackSma = 9_600.0,
                resumeSma = 9_800.0,
                peakClose = 10_600.0,
                pullbackLowClose = 9_700.0,
                pullbackLow = 9_600.0,
                levels = levels,
            ),
        )

    @Test
    fun `a pullback signal stops below its pullback low and is held up to its own maximum`() {
        val bars = after(10_000 to 10_050, 9_400 to 9_450)
        val out = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(rules, pullback(), bars))
        assertEquals(bd(9_500), out.plan.stop, "pullback low 9,600 - ATR 0.5x")
        assertEquals(bd(11_500), out.plan.target)
        assertEquals(RuleEvaluatorService.LEVEL_STOP, out.exitRuleId)
        val held = assertIs<SignalOutcome.Closed>(SignalOutcomeService.follow(rules, pullback(), after(*Array(12) { 10_000 to 10_050 })))
        assertEquals(RuleEvaluatorService.MAX_HOLDING, held.exitRuleId)
        assertEquals(rules.pullback.maxHoldingTradingDays, held.heldTradingDays)
    }

    @Test
    fun `a pullback signal is not entered below its low or without room`() {
        assertEquals(
            SignalOutcome.NotEntered(Rejection.BELOW_PULLBACK_LOW),
            SignalOutcomeService.follow(rules, pullback(), after(9_600 to 9_700)),
        )
        assertEquals(
            SignalOutcome.NotEntered(Rejection.NO_ROOM),
            SignalOutcomeService.follow(rules, pullback(levels = listOf(10_200.0)), after(10_000 to 10_050)),
        )
    }
}
