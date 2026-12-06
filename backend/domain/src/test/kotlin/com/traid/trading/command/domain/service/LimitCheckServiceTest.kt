package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.LimitDecision
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.PricingOptions
import com.traid.trading.command.domain.vo.RejectReason
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.UnsettledFx
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LimitCheckServiceTest {
    private val limits = TradingLimits()
    private val today = LocalDate.of(2026, 11, 19)
    private val at = Instant.parse("2026-11-19T01:00:00Z")
    private val ledger = DailyLedger(PaperBook.RULES, today)

    private fun bd(s: String) = BigDecimal(s)

    private fun buy(
        symbol: String = "005930",
        qty: Int = 5,
        limit: String = "10000",
        last: String = "10000",
    ) = OrderIntent(
        PaperBook.RULES,
        ruleId = "entry.judgment_sma",
        kind = OrderKind.ENTRY,
        symbol = Symbol(symbol),
        market = Market.KR,
        side = Side.BUY,
        quantity = qty,
        limitPrice = bd(limit),
        lastPrice = bd(last),
        notionalKrw = bd(limit).multiply(BigDecimal(qty)),
        snapshot = InputSnapshot(at, emptyMap()),
    )

    private fun sell(
        symbol: String = "005930",
        qty: Int = 5,
        limit: String = "9950",
        last: String = "10000",
        kind: OrderKind = OrderKind.EXIT,
    ) = buy(symbol, qty, limit, last).copy(kind = kind, side = Side.SELL)

    private fun pos(
        symbol: String,
        qty: Int = 5,
        avg: String = "10000",
    ) = Position(PaperBook.RULES, Symbol(symbol), Market.KR, qty, bd(avg), BigDecimal.ZERO, at, "entry.judgment_sma", OrderId("e-$symbol"))

    private fun check(
        intent: OrderIntent,
        portfolio: Portfolio = Portfolio(PaperBook.RULES),
        l: DailyLedger = ledger,
        lim: TradingLimits = limits,
        fx: BigDecimal = BigDecimal.ONE,
        unsettled: UnsettledFx = UnsettledFx.NONE,
    ) = LimitCheckService.check(intent, portfolio, l, lim, fx, unsettled)

    private fun assertRejected(
        reason: RejectReason,
        d: LimitDecision,
    ) = assertEquals(reason, assertIs<LimitDecision.Rejected>(d).reason)

    @Test
    fun approvesOrderWithinAllLimitsAndReportsState() {
        val d = assertIs<LimitDecision.Approved>(check(buy()))
        assertEquals(0, d.state.ordersToday)
        assertEquals(10, d.state.maxOrdersPerDay)
        assertEquals(false, d.state.buysHalted)
    }

    @Test
    fun priceBandRejectsMoreThanTwoPercentAway() {
        assertRejected(RejectReason.PRICE_BAND, check(buy(limit = "10201")))
        assertRejected(RejectReason.PRICE_BAND, check(buy(limit = "9799")))
        assertIs<LimitDecision.Approved>(check(buy(limit = "10200")))
    }

    @Test
    fun priceBandIsConfigurable() {
        val wide = limits.copy(priceBandPct = bd("5"))
        assertIs<LimitDecision.Approved>(check(buy(limit = "10400"), lim = wide))
        val narrow = limits.copy(priceBandPct = bd("0.5"))
        assertRejected(RejectReason.PRICE_BAND, check(buy(limit = "10100"), lim = narrow))
    }

    @Test
    fun priceBandAppliesToSellsToo() {
        val p = Portfolio(PaperBook.RULES, positions = listOf(pos("005930")))
        assertRejected(RejectReason.PRICE_BAND, check(sell(limit = "9700"), p))
    }

    @Test
    fun rejectsNonPositiveQuantityOrPrice() {
        assertRejected(RejectReason.INVALID_ORDER, check(buy(qty = 0)))
        assertRejected(RejectReason.INVALID_ORDER, check(buy(limit = "0")))
    }

    @Test
    fun dailyLossStopsNewBuysButNotSells() {
        val lost = ledger.copy(realizedPnlKrw = bd("-30000"))
        assertRejected(RejectReason.DAILY_LOSS, check(buy(), l = lost))
        val p = Portfolio(PaperBook.RULES, positions = listOf(pos("005930")))
        assertIs<LimitDecision.Approved>(check(sell(), p, lost))
        assertEquals(true, check(sell(), p, lost).state.buysHalted)
    }

    @Test
    fun lossJustInsideLimitStillAllowsBuy() {
        assertIs<LimitDecision.Approved>(check(buy(), l = ledger.copy(realizedPnlKrw = bd("-29999"))))
    }

    @Test
    fun orderCountStopsNewBuysButNotSells() {
        val busy = ledger.copy(ordersSubmitted = 10)
        assertRejected(RejectReason.ORDER_COUNT, check(buy(), l = busy))
        val p = Portfolio(PaperBook.RULES, positions = listOf(pos("005930")))
        assertIs<LimitDecision.Approved>(check(sell(), p, busy))
        assertIs<LimitDecision.Approved>(check(sell(kind = OrderKind.PROTECTIVE, limit = "9500"), p, busy))
    }

    @Test
    fun maxHoldingsBlocksNewSymbolButNotExistingOne() {
        val full = Portfolio(PaperBook.RULES, positions = listOf("000001", "000002", "000003", "000004", "000005").map { pos(it, qty = 1) })
        assertRejected(RejectReason.MAX_HOLDINGS, check(buy("005930"), full))
        assertIs<LimitDecision.Approved>(check(buy("000001", qty = 1), full))
    }

    @Test
    fun openBuyOrdersCountAsHoldings() {
        val p =
            Portfolio(
                PaperBook.RULES,
                positions = listOf("000001", "000002", "000003", "000004").map { pos(it, qty = 1) },
                openBuySymbols = setOf(Symbol("000009")),
            )
        assertRejected(RejectReason.MAX_HOLDINGS, check(buy("005930"), p))
    }

    @Test
    fun perSymbolAmountCountsExistingExposure() {
        assertIs<LimitDecision.Approved>(check(buy(qty = 50)))
        assertRejected(RejectReason.SYMBOL_MAX_AMOUNT, check(buy(qty = 51)))
        val p = Portfolio(PaperBook.RULES, positions = listOf(pos("005930", qty = 30)))
        assertRejected(RejectReason.SYMBOL_MAX_AMOUNT, check(buy(qty = 21), p))
    }

    @Test
    fun sellCannotExceedPosition() {
        assertRejected(RejectReason.SELL_EXCEEDS_POSITION, check(sell()))
        val p = Portfolio(PaperBook.RULES, positions = listOf(pos("005930", qty = 4)))
        assertRejected(RejectReason.SELL_EXCEEDS_POSITION, check(sell(qty = 5), p))
    }

    @Test
    fun protectiveStopTriggerPriceIsNotPriceBanded() {
        val p = Portfolio(PaperBook.RULES, positions = listOf(pos("005930")))
        assertIs<LimitDecision.Approved>(check(sell(kind = OrderKind.PROTECTIVE, limit = "9500"), p))
    }

    @Test
    fun rejectedDecisionCarriesStateForTheRecord() {
        val d = assertIs<LimitDecision.Rejected>(check(buy(), l = ledger.copy(ordersSubmitted = 10)))
        assertEquals(10, d.state.ordersToday)
        assertTrue(d.state.buysHalted)
    }

    @Test
    fun foreignCurrencyExposureUsesFx() {
        val usBuy = buy(limit = "100", last = "100", qty = 3).copy(market = Market.US, notionalKrw = bd("420000"))
        val usPos = pos("AAPL", qty = 1, avg = "100").copy(market = Market.US)
        assertRejected(
            RejectReason.SYMBOL_MAX_AMOUNT,
            check(usBuy.copy(symbol = Symbol("AAPL")), Portfolio(PaperBook.RULES, positions = listOf(usPos)), fx = bd("1400")),
        )
    }

    @Test
    fun notionalIsDerivedFromLimitAndFxNotFromTheCallersNumber() {
        val lying = buy(qty = 60, limit = "10000", last = "10000").copy(notionalKrw = BigDecimal.ZERO)
        assertRejected(RejectReason.SYMBOL_MAX_AMOUNT, check(lying))
    }

    @Test
    fun pendingBuysOnTheSameSymbolCountTowardsTheSymbolLimit() {
        val pending =
            Portfolio(
                PaperBook.RULES,
                openBuySymbols = setOf(Symbol("005930")),
                pendingBuyNative =
                    mapOf(
                        Symbol("005930") to bd("400000"),
                    ),
            )
        assertRejected(RejectReason.SYMBOL_MAX_AMOUNT, check(buy(qty = 20), pending))
        assertIs<LimitDecision.Approved>(check(buy(qty = 5), pending))
    }

    @Test
    fun protectiveOrderMustSell() {
        assertRejected(RejectReason.INVALID_ORDER, check(buy().copy(kind = OrderKind.PROTECTIVE)))
    }

    @Test
    fun tradingDayRollsAtEightKstSoTheUsSessionStaysInOneDay() {
        assertEquals(LocalDate.of(2026, 11, 19), TradingDayService.of(Instant.parse("2026-11-19T14:30:00Z")))
        assertEquals(LocalDate.of(2026, 11, 19), TradingDayService.of(Instant.parse("2026-11-19T20:00:00Z")))
        assertEquals(LocalDate.of(2026, 11, 20), TradingDayService.of(Instant.parse("2026-11-19T23:00:00Z")))
        assertEquals(LocalDate.of(2026, 11, 19), TradingDayService.of(Instant.parse("2026-11-19T22:59:59Z")))
    }

    @Test
    fun ruleSetValidationFindsInconsistentRules() {
        val ok = RuleSet(version = "v1", primaryModel = "jev")
        assertTrue(RuleSetValidatorService.problems(ok, TradingLimits()).isEmpty())
        val bad = ok.copy(pricing = PricingOptions(sellOffsetPct = BigDecimal("3")))
        assertTrue(RuleSetValidatorService.problems(bad, TradingLimits()).any { it.contains("sellOffsetPct") })
    }

    @Test
    fun kindAndSideMismatchesAreRejected() {
        assertRejected(RejectReason.INVALID_ORDER, check(buy().copy(kind = OrderKind.EXIT)))
        assertRejected(RejectReason.INVALID_ORDER, check(buy().copy(kind = OrderKind.PROTECTIVE)))
        assertRejected(RejectReason.INVALID_ORDER, check(sell().copy(kind = OrderKind.ENTRY)))
    }

    @Test
    fun anUnsettledFxLossFailsTheDailyLossLimitClosedForBuysButNotForSellsOrGains() {
        val buy = buy(qty = 1)
        val rejected = check(buy, unsettled = UnsettledFx(count = 1, lossCount = 1))
        assertEquals(RejectReason.DAILY_LOSS, (rejected as LimitDecision.Rejected).reason)
        assertTrue(rejected.state.buysHalted)
        assertTrue(check(buy, unsettled = UnsettledFx(count = 1, lossCount = 0)) is LimitDecision.Approved)
        val exit =
            check(sell(qty = 5), portfolio = Portfolio(PaperBook.RULES, positions = listOf(pos("005930"))), unsettled = UnsettledFx(1, 1))
        assertTrue(exit is LimitDecision.Approved)
        assertEquals(false, DailyLedger(PaperBook.RULES, today).dailyLossReached(limits))
    }
}
