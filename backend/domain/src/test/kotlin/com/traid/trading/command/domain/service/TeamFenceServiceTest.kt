package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.SymbolSnapshot
import com.traid.trading.command.domain.vo.TeamAction
import com.traid.trading.command.domain.vo.TeamDecisionInput
import com.traid.trading.command.domain.vo.TeamFenceOutcome
import com.traid.trading.command.domain.vo.TeamRule
import com.traid.trading.command.domain.vo.TradingLimits
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-0037 6절의 울타리. 팀이 무엇을 내든 대상·수량·지정가·보호 손절·최대 보유는 엔진이 정한다. */
class TeamFenceServiceTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z")
    private val samsung = Symbol("005930")
    private val apple = Symbol("AAPL")
    private val team = TeamRule(enabled = true)
    private val limits = TradingLimits()
    private val entryDay = LocalDate.of(2026, 11, 2)

    private fun bd(s: String) = BigDecimal(s)

    private fun decision(
        action: TeamAction = TeamAction.BUY,
        weight: String = "0.5",
        stop: String? = null,
        symbol: Symbol = samsung,
        market: Market = Market.KR,
        seq: Int = 1,
        decidedAt: Instant = now.minusSeconds(60),
        validUntil: Instant = now.plus(Duration.ofHours(3)),
        target: String? = null,
    ) = TeamDecisionInput("d1", "m1", seq, market, symbol, action, bd(weight), stop?.let(::bd), target?.let(::bd), 5, decidedAt, validUntil)

    private fun snapshot(
        last: String = "10000",
        symbol: Symbol = samsung,
        market: Market = Market.KR,
        closes: List<DailyClose> = emptyList(),
    ) = SymbolSnapshot(symbol, market, bd(last), now, closes)

    private fun at(date: LocalDate): Instant = date.atTime(1, 0).toInstant(ZoneOffset.UTC)

    private fun weekdaysAfter(
        start: LocalDate,
        n: Int,
    ): List<LocalDate> =
        generateSequence(start.plusDays(1)) { it.plusDays(1) }
            .filter { it.dayOfWeek.value in 1..5 }
            .take(n)
            .toList()

    private fun nextWeekday(d: LocalDate): LocalDate = weekdaysAfter(d, 1).single()

    private fun position(
        qty: Int = 7,
        avg: String = "10000",
        max: Int? = 20,
        openedOn: LocalDate = entryDay,
    ) = Position(
        PaperBook.TEAM,
        samsung,
        Market.KR,
        qty,
        bd(avg),
        bd("10"),
        at(openedOn),
        TeamFenceService.BUY,
        OrderId("o-1"),
        exitPolicy = ExitPolicy.LEVEL,
        stopPrice = bd("9500"),
        maxHoldingTradingDays = max,
    )

    private fun decide(
        d: TeamDecisionInput = decision(),
        portfolio: Portfolio = Portfolio(PaperBook.TEAM),
        inScope: Boolean = true,
        marketOpen: Boolean = true,
        snap: SymbolSnapshot? = snapshot(),
        fx: BigDecimal? = BigDecimal.ONE,
        used: Set<String> = emptySet(),
        at: Instant = now,
    ) = TeamFenceService.decide(team, limits, d, portfolio, inScope, marketOpen, snap, fx, used, "v1", at)

    private fun submitted(o: TeamFenceOutcome) = assertIs<TeamFenceOutcome.Submit>(o).intent

    private fun rejected(o: TeamFenceOutcome) = assertIs<TeamFenceOutcome.Rejected>(o).reason

    @Test
    fun aBuyOutsideTheEngineScopeIsRejected() {
        assertEquals(Rejection.OUT_OF_SCOPE, rejected(decide(inScope = false)))
        // 대상 범위는 매수에만 본다. 이미 든 종목은 대상에서 빠져도 팔 수 있다.
        val held = Portfolio(PaperBook.TEAM, positions = listOf(position()))
        assertEquals(Side.SELL, submitted(decide(decision(TeamAction.SELL), held, inScope = false)).side)
    }

    @Test
    fun theQuantityIsTheTargetWeightOfThePerSymbolLimitAtTheLimitPrice() {
        val kr = submitted(decide(decision(weight = "0.5")))
        assertEquals(bd("10200"), kr.limitPrice)
        assertEquals(24, kr.quantity, "0.5 x 500,000 KRW / 10,200 = 24.5")
        assertEquals(OrderKind.ENTRY, kr.kind)
        assertEquals(PaperBook.TEAM, kr.book)
        assertEquals(TeamFenceService.BUY, kr.ruleId)
        assertTrue(kr.notionalKrw!! <= limits.perSymbolMaxKrw)

        val us =
            submitted(
                decide(
                    decision(weight = "1", symbol = apple, market = Market.US),
                    snap = snapshot("100", apple, Market.US),
                    fx = bd("1400"),
                ),
            )
        assertEquals(0, bd("102.00").compareTo(us.limitPrice))
        assertEquals(3, us.quantity, "500,000 KRW / 1,400 = 357.14 USD; / 102 = 3.5")
        assertEquals(0, bd("428400").compareTo(us.notionalKrw), "102 x 3 x 1400")
        assertTrue(us.notionalKrw!! <= limits.perSymbolMaxKrw)
    }

    @Test
    fun aWeightThatBuysLessThanOneShareOrIsOutOfRangeIsRejected() {
        assertEquals(Rejection.TOO_SMALL, rejected(decide(decision(weight = "0.01"))), "5,000 KRW buys no share at 10,200")
        assertEquals(Rejection.TOO_SMALL, rejected(decide(decision(weight = "0"))))
        assertEquals(Rejection.TEAM_WEIGHT_OUT_OF_RANGE, rejected(decide(decision(weight = "1.5"))))
        assertEquals(Rejection.NO_FX, rejected(decide(decision(symbol = apple, market = Market.US), fx = null)))
        assertEquals(Rejection.NO_QUOTE, rejected(decide(snap = null)))
        assertEquals(Rejection.MARKET_CLOSED, rejected(decide(marketOpen = false)))
    }

    @Test
    fun theLimitPriceIsTheLastPricePlusOrMinusTheBandRoundedInside() {
        val buy = submitted(decide(snap = snapshot("10033")))
        assertEquals(bd("10233"), buy.limitPrice, "10033 x 1.02 = 10233.66, rounded down")
        assertEquals(bd("10033"), buy.lastPrice)
        val held = Portfolio(PaperBook.TEAM, positions = listOf(position()))
        val sell = submitted(decide(decision(TeamAction.SELL), held, snap = snapshot("10033")))
        assertEquals(bd("9833"), sell.limitPrice, "10033 x 0.98 = 9832.34, rounded up")

        val usBuy =
            submitted(decide(decision(symbol = apple, market = Market.US), snap = snapshot("123.45", apple, Market.US), fx = bd("1400")))
        assertEquals(0, bd("125.91").compareTo(usBuy.limitPrice), "123.45 x 1.02 = 125.919, rounded down")
        val usHeld = Portfolio(PaperBook.TEAM, positions = listOf(position().copy(symbol = apple, market = Market.US)))
        val usSell =
            submitted(
                decide(decision(TeamAction.SELL, symbol = apple, market = Market.US), usHeld, snap = snapshot("123.45", apple, Market.US)),
            )
        assertEquals(0, bd("120.99").compareTo(usSell.limitPrice), "123.45 x 0.98 = 120.981, rounded up")
    }

    @Test
    fun theTeamStopIsUsedInsideTwoToTenPercentAndFivePercentOtherwise() {
        fun stopOf(stop: String?) =
            submitted(decide(decision(stop = stop))).snapshot.values.let {
                BigDecimal(it.getValue(PlanKeys.STOP_PRICE)) to it.getValue("stopSource")
            }
        assertEquals(bd("9500") to "team", stopOf("9500"))
        assertEquals(bd("9800") to "team", stopOf("9800"), "-2% is inside")
        assertEquals(bd("9000") to "team", stopOf("9000"), "-10% is inside")
        assertEquals(bd("9500") to "default", stopOf("9900"), "-1% is too tight")
        assertEquals(bd("9500") to "default", stopOf("8900"), "-11% is too wide")
        assertEquals(bd("9500") to "default", stopOf("10500"), "a stop above the price")
        assertEquals(bd("9500") to "default", stopOf(null))
    }

    @Test
    fun everyBuyCarriesAProtectiveStopBelowThePriceAndTheFenceItWasSetIn() {
        for (stop in listOf(null, "9500", "9800", "9000", "9999", "1", "20000")) {
            val v = submitted(decide(decision(stop = stop))).snapshot.values
            val placed = BigDecimal(assertNotNull(v[PlanKeys.STOP_PRICE], "stop for $stop"))
            assertTrue(placed < bd("10000") && placed >= bd("9000"), "stop $placed for team $stop")
            assertEquals(ExitPolicy.LEVEL.name, v[PlanKeys.EXIT_POLICY])
            assertEquals("2", v[PlanKeys.TEAM_MIN_STOP_PCT])
            assertEquals("10", v[PlanKeys.TEAM_MAX_STOP_PCT])
            assertEquals("5", v[PlanKeys.TEAM_DEFAULT_STOP_PCT])
            assertEquals("20", v[PlanKeys.MAX_HOLDING])
            assertEquals("d1", v[PlanKeys.TEAM_DECISION_ID])
            assertEquals("m1", v[PlanKeys.TEAM_MEETING_ID])
            assertEquals("1", v[PlanKeys.TEAM_DECISION_SEQ])
            assertEquals(stop, v[PlanKeys.TEAM_STOP_PRICE])
        }
        // 팀의 목표가는 기록만 하고 청산 계획(targetPrice)으로 옮기지 않는다.
        val withTarget = submitted(decide(decision(target = "12000"))).snapshot.values
        assertNull(withTarget[PlanKeys.TARGET_PRICE])
        assertEquals("12000", withTarget["teamTargetPrice"])
    }

    @Test
    fun theStopIsSetAgainAtTheFillPriceAndStaysInsideTheFence() {
        fun valuesFor(stop: String?) = submitted(decide(decision(stop = stop))).snapshot.values

        // 주문 때 -10%였던 팀 손절가가 체결가가 오르면 -10%를 넘으므로 기본값으로 바뀐다.
        assertEquals(bd("9690"), TeamFenceService.protectiveStopAtFill(valuesFor("9000"), Market.KR, bd("10200")))
        // 체결가가 손절가 가까이로 내려가면 -2%보다 좁아지므로 기본값으로 바뀐다.
        assertEquals(bd("9120"), TeamFenceService.protectiveStopAtFill(valuesFor("9500"), Market.KR, bd("9600")))
        // 체결가가 손절가 아래로 내려가도 손절가는 체결가 아래다.
        assertEquals(bd("8930"), TeamFenceService.protectiveStopAtFill(valuesFor("9500"), Market.KR, bd("9400")))
        assertEquals(bd("9500"), TeamFenceService.protectiveStopAtFill(valuesFor("9500"), Market.KR, bd("10000")))

        for (stop in listOf(null, "9000", "9500", "9800")) {
            for (avg in listOf("8000", "9000", "9400", "9600", "9999", "10000", "10200", "11000")) {
                val placed = TeamFenceService.protectiveStopAtFill(valuesFor(stop), Market.KR, bd(avg))
                assertTrue(placed < bd(avg), "stop $placed below fill $avg (team $stop)")
                assertTrue(placed >= bd(avg).multiply(bd("0.9")), "stop $placed within -10% of fill $avg (team $stop)")
                assertTrue(placed <= bd(avg).multiply(bd("0.98")), "stop $placed at least -2% from fill $avg (team $stop)")
            }
        }
    }

    @Test
    fun aMissingOrTamperedFenceRecordFallsBackToTheAdrRange() {
        assertEquals(bd("9500"), TeamFenceService.protectiveStopAtFill(emptyMap(), Market.KR, bd("10000")))
        val loosened =
            mapOf(
                PlanKeys.TEAM_STOP_PRICE to "9900",
                PlanKeys.TEAM_MIN_STOP_PCT to "1",
                PlanKeys.TEAM_MAX_STOP_PCT to "10",
                PlanKeys.TEAM_DEFAULT_STOP_PCT to "5",
            )
        assertEquals(bd("9500"), TeamFenceService.protectiveStopAtFill(loosened, Market.KR, bd("10000")), "-1% is outside the ADR range")
        val broken = mapOf(PlanKeys.TEAM_STOP_PRICE to "x", PlanKeys.TEAM_MIN_STOP_PCT to "two")
        assertEquals(bd("9500"), TeamFenceService.protectiveStopAtFill(broken, Market.KR, bd("10000")))
    }

    @Test
    fun anExpiredOrFutureDecisionIsRejected() {
        assertEquals(Rejection.TEAM_DECISION_EXPIRED, rejected(decide(decision(validUntil = now))))
        assertEquals(Rejection.TEAM_DECISION_EXPIRED, rejected(decide(decision(validUntil = now.minusSeconds(1)))))
        assertEquals(Rejection.TEAM_DECISION_EXPIRED, rejected(decide(decision(decidedAt = now.plusSeconds(1)))))
        submitted(decide(decision(decidedAt = now, validUntil = now.plusSeconds(1))))
    }

    @Test
    fun aDecisionItemIsNotUsedTwice() {
        assertEquals(Rejection.TEAM_DECISION_USED, rejected(decide(used = setOf("d1#1"))))
        submitted(decide(decision(seq = 2), used = setOf("d1#1")))
        val held = Portfolio(PaperBook.TEAM, positions = listOf(position()))
        assertEquals(Rejection.TEAM_DECISION_USED, rejected(decide(decision(TeamAction.SELL), held, used = setOf("d1#1"))))
    }

    @Test
    fun aSellOfASymbolNotHeldIsRejected() {
        assertEquals(Rejection.TEAM_SELL_NOT_HELD, rejected(decide(decision(TeamAction.SELL))))
    }

    @Test
    fun aSellSellsTheWholePosition() {
        val held = Portfolio(PaperBook.TEAM, positions = listOf(position(qty = 7)))
        val sell = submitted(decide(decision(TeamAction.SELL, weight = "0.1"), held))
        assertEquals(7, sell.quantity)
        assertEquals(Side.SELL, sell.side)
        assertEquals(OrderKind.EXIT, sell.kind)
        assertEquals(TeamFenceService.SELL, sell.ruleId)
        assertEquals("d1", sell.snapshot.values[PlanKeys.TEAM_DECISION_ID])
        val selling = held.copy(openSellSymbols = setOf(samsung))
        assertEquals(Rejection.ALREADY_HELD_OR_OPEN, rejected(decide(decision(TeamAction.SELL), selling)))
    }

    @Test
    fun holdOrBuyOfAHeldSymbolOnlyExtendsTheMaxHolding() {
        val decidedOn = LocalDate.of(2026, 11, 19)
        val closes = weekdaysAfter(entryDay, 12).map { DailyClose(it, bd("10000")) }
        assertEquals(LocalDate.of(2026, 11, 18), closes.last().date)
        val p = position(max = 20)
        val held = Portfolio(PaperBook.TEAM, positions = listOf(p))
        val snap = snapshot(closes = closes)

        for (action in listOf(TeamAction.HOLD, TeamAction.BUY)) {
            val extended = assertIs<TeamFenceOutcome.Extend>(decide(decision(action, decidedAt = at(decidedOn)), held, snap = snap))
            assertEquals(20, extended.fromDays)
            assertEquals(33, extended.toDays, "13 trading days held on the decision day + 20")
            assertEquals(33, extended.position.maxHoldingTradingDays)
            assertEquals(p.quantity, extended.position.quantity)
        }

        val again = Portfolio(PaperBook.TEAM, positions = listOf(p.copy(maxHoldingTradingDays = 33)))
        assertEquals(TeamFenceOutcome.NoOrder, decide(decision(TeamAction.HOLD, decidedAt = at(decidedOn)), again, snap = snap))
        val longer = Portfolio(PaperBook.TEAM, positions = listOf(p.copy(maxHoldingTradingDays = 40)))
        assertEquals(TeamFenceOutcome.NoOrder, decide(decision(TeamAction.HOLD, decidedAt = at(decidedOn)), longer, snap = snap))
        assertEquals(TeamFenceOutcome.NoOrder, decide(decision(TeamAction.HOLD, decidedAt = at(decidedOn)), held, snap = snapshot()))
        assertEquals(TeamFenceOutcome.NoOrder, decide(decision(TeamAction.HOLD)))
    }

    /**
     * 장 마감 뒤 사건 회의의 결정이 끝나면 그 결정에 가려졌던 장전 결정이 다시 유효해진다(ADR-0038 4절).
     * 되살아난 결정이 최대 보유를 늘리지 않게, 연장은 결정한 매매일의 장 마감 전까지만 한다. 장 시작 전 연장은 그대로 한다.
     */
    @Test
    fun aPreOpenDecisionUncoveredAfterTheCloseDoesNotExtendTheMaxHolding() {
        val decidedOn = LocalDate.of(2026, 11, 19)
        val closes = weekdaysAfter(entryDay, 12).map { DailyClose(it, bd("10000")) }
        val held = Portfolio(PaperBook.TEAM, positions = listOf(position(max = 20)))
        val snap = snapshot(closes = closes)
        val preOpen = Instant.parse("2026-11-18T23:20:00Z")
        val validUntil = Instant.parse("2026-11-19T23:20:00Z")

        for (action in listOf(TeamAction.HOLD, TeamAction.BUY)) {
            val d = decision(action, decidedAt = preOpen, validUntil = validUntil)
            assertIs<TeamFenceOutcome.Extend>(
                decide(d, held, marketOpen = false, snap = snap, at = Instant.parse("2026-11-18T23:25:00Z")),
                "before the open",
            )
            assertIs<TeamFenceOutcome.Extend>(decide(d, held, snap = snap, at = Instant.parse("2026-11-19T03:00:00Z")), "in session")
            for (after in listOf("2026-11-19T06:30:00Z", "2026-11-19T07:10:00Z", "2026-11-19T23:00:00Z")) {
                assertEquals(
                    TeamFenceOutcome.NoOrder,
                    decide(d, held, marketOpen = false, snap = snap, at = Instant.parse(after)),
                    "$action after the close of $decidedOn at $after",
                )
            }
        }
    }

    @Test
    fun aTeamPositionIsSoldAfterTwentyTradingDays() {
        val p = position(qty = 7, max = 20)
        val portfolio = Portfolio(PaperBook.TEAM, positions = listOf(p))

        fun exitAfter(
            closesAfterEntry: Int,
            position: Position = p,
            book: Portfolio = portfolio,
        ): OrderIntent? {
            val closes = weekdaysAfter(entryDay, closesAfterEntry)
            val today = nextWeekday(closes.last())
            val snap = SymbolSnapshot(samsung, Market.KR, bd("10100"), at(today), closes.map { DailyClose(it, bd("10000")) })
            return TeamFenceService.maxHoldingExit(team, limits, position, snap, book, "v1", at(today))
        }

        assertNull(exitAfter(18), "19 trading days held")
        val exit = assertNotNull(exitAfter(19), "20 trading days held")
        assertEquals(TeamFenceService.MAX_HOLDING, exit.ruleId)
        assertEquals(OrderKind.EXIT, exit.kind)
        assertEquals(Side.SELL, exit.side)
        assertEquals(7, exit.quantity)
        assertEquals(PaperBook.TEAM, exit.book)
        assertEquals(bd("9898"), exit.limitPrice, "10100 x 0.98, rounded up")
        assertEquals("20", exit.snapshot.values["heldTradingDays"])

        assertNull(exitAfter(19, p.copy(maxHoldingTradingDays = 33)), "the team extended it")
        assertNotNull(exitAfter(19, p.copy(maxHoldingTradingDays = null)), "no plan falls back to team.maxHoldingTradingDays")
        assertNull(exitAfter(25, book = portfolio.copy(openSellSymbols = setOf(samsung))), "a sell is already open")
    }

    @Test
    fun teamDecisionsTradeOnlyTheTeamBook() {
        assertFailsWith<IllegalArgumentException> { decide(portfolio = Portfolio(PaperBook.RULES)) }
        val rulesPosition = position().copy(book = PaperBook.RULES)
        assertFailsWith<IllegalArgumentException> {
            TeamFenceService.maxHoldingExit(team, limits, rulesPosition, snapshot(), Portfolio(PaperBook.RULES), "v1", now)
        }
    }

    @Test
    fun theTeamRuleRefusesAFenceLooserThanTheAdr() {
        assertFailsWith<IllegalArgumentException> { TeamRule(minStopPct = bd("1.9")) }
        assertFailsWith<IllegalArgumentException> { TeamRule(maxStopPct = bd("10.1")) }
        assertFailsWith<IllegalArgumentException> { TeamRule(maxHoldingTradingDays = 0) }
        assertFailsWith<IllegalArgumentException> { TeamRule(maxHoldingTradingDays = 21) }
        assertFailsWith<IllegalArgumentException> { TeamRule(minStopPct = bd("5"), maxStopPct = bd("5"), defaultStopPct = bd("5")) }
        assertFailsWith<IllegalArgumentException> { TeamRule(defaultStopPct = bd("11")) }
        assertFailsWith<IllegalArgumentException> { TeamRule(defaultStopPct = bd("1")) }
        TeamRule(minStopPct = bd("2"), maxStopPct = bd("10"), defaultStopPct = bd("2"), maxHoldingTradingDays = 1)
        TeamRule(minStopPct = bd("3"), maxStopPct = bd("8"), defaultStopPct = bd("8"), maxHoldingTradingDays = 20)
    }

    /** ADR-0038 4절: 같은 종목에 유효한 결정이 둘 이상이면 가장 늦게 정한 것만 쓴다. */
    @Test
    fun onlyTheLatestDecisionPerSymbolIsKept() {
        val early = decision(TeamAction.BUY, decidedAt = now.minusSeconds(3600)).copy(decisionId = "pre-open")
        val late = decision(TeamAction.SELL, decidedAt = now.minusSeconds(60)).copy(decisionId = "event")
        val other =
            decision(
                TeamAction.HOLD,
                symbol = Symbol("000660"),
                decidedAt = now.minusSeconds(3600),
            ).copy(decisionId = "pre-open", seq = 2)
        val us = decision(TeamAction.BUY, symbol = samsung, market = Market.US, decidedAt = now.minusSeconds(3600)).copy(decisionId = "us")
        assertEquals(listOf(other, us, late), TeamFenceService.latestPerSymbol(listOf(late, early, other, us)))
        assertEquals(listOf(late), TeamFenceService.latestPerSymbol(listOf(early, late)))
    }
}
