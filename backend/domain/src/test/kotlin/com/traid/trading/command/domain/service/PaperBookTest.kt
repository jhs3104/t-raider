package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.ClosedOutcome
import com.traid.trading.command.domain.vo.Fill
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.LimitDecision
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Portfolio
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
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** ADR-0037 1단계: 주문·보유·장부·거래는 자기 장부를 갖고, 한도는 같은 장부끼리만 견준다. */
class PaperBookTest {
    private val at = Instant.parse("2026-11-19T01:00:00Z")
    private val today = LocalDate.of(2026, 11, 19)
    private val sym = Symbol("005930")

    private fun bd(s: String) = BigDecimal(s)

    private fun intent(
        book: PaperBook,
        side: Side = Side.BUY,
        qty: Int = 5,
    ) = OrderIntent(
        book = book,
        ruleId = "entry.judgment_sma",
        kind = if (side == Side.BUY) OrderKind.ENTRY else OrderKind.EXIT,
        symbol = sym,
        market = Market.KR,
        side = side,
        quantity = qty,
        limitPrice = bd("10000"),
        lastPrice = bd("10000"),
        notionalKrw = bd("10000").multiply(BigDecimal(qty)),
        snapshot = InputSnapshot(at, emptyMap()),
    )

    private fun order(intent: OrderIntent): Order =
        Order.create(
            intent,
            OrderId("o-${intent.book}-${intent.side}"),
            LimitCheckService.stateOf(
                intent,
                Portfolio(intent.book),
                DailyLedger(intent.book, today),
                TradingLimits(),
                BigDecimal.ONE,
                UnsettledFx.NONE,
            ),
            at,
        )

    private fun fill(o: Order) = Fill("f-${o.id}", o.id, sym, Market.KR, o.side, o.quantity, bd("10000"), bd("1"), at, true)

    @Test
    fun anIntentIsNeverCheckedAgainstAnotherBooksPortfolioOrLedger() {
        val team = intent(PaperBook.TEAM)
        val wrongPortfolio =
            LimitCheckService.check(
                team,
                Portfolio(PaperBook.RULES),
                DailyLedger(PaperBook.TEAM, today),
                TradingLimits(),
                BigDecimal.ONE,
                UnsettledFx.NONE,
            )
        assertEquals(RejectReason.INVALID_ORDER, assertIs<LimitDecision.Rejected>(wrongPortfolio).reason)
        val wrongLedger =
            LimitCheckService.check(
                team,
                Portfolio(PaperBook.TEAM),
                DailyLedger(PaperBook.RULES, today),
                TradingLimits(),
                BigDecimal.ONE,
                UnsettledFx.NONE,
            )
        assertEquals(RejectReason.INVALID_ORDER, assertIs<LimitDecision.Rejected>(wrongLedger).reason)
        assertIs<LimitDecision.Approved>(
            LimitCheckService.check(
                team,
                Portfolio(PaperBook.TEAM),
                DailyLedger(PaperBook.TEAM, today),
                TradingLimits(),
                BigDecimal.ONE,
                UnsettledFx.NONE,
            ),
        )
    }

    @Test
    fun anOrderAndThePositionAndTradeItMakesStayInTheIntentsBook() {
        val buy = order(intent(PaperBook.TEAM))
        assertEquals(PaperBook.TEAM, buy.book)
        val opened = assertNotNull(PositionBookService.apply(null, buy, fill(buy), BigDecimal.ONE).position)
        assertEquals(PaperBook.TEAM, opened.book)

        val sell = order(intent(PaperBook.TEAM, Side.SELL))
        val closed = PositionBookService.apply(opened, sell, fill(sell), BigDecimal.ONE)
        assertEquals(PaperBook.TEAM, assertNotNull(closed.closedTrade).book)
        val pending = PositionBookService.apply(opened, sell, fill(sell), null).closed
        assertEquals(PaperBook.TEAM, assertIs<ClosedOutcome.Pending>(pending).trade.book)
        assertEquals(PaperBook.TEAM, pending.trade.settle(BigDecimal.ONE).book)
    }

    @Test
    fun aFillCannotChangeAPositionOfAnotherBook() {
        val held = Position(PaperBook.RULES, sym, Market.KR, 5, bd("10000"), BigDecimal.ZERO, at, "entry.judgment_sma", OrderId("e1"))
        val teamSell = order(intent(PaperBook.TEAM, Side.SELL))
        assertFailsWith<IllegalArgumentException> { PositionBookService.apply(held, teamSell, fill(teamSell), BigDecimal.ONE) }
    }

    @Test
    fun theRuleEvaluatorOnlyTradesTheRulesBook() {
        val rules = RuleSet(version = "v1", primaryModel = "jev")
        val held = Position(PaperBook.RULES, sym, Market.KR, 5, bd("10000"), BigDecimal.ZERO, at, "entry.judgment_sma", OrderId("e1"))
        assertEquals(PaperBook.RULES, RuleEvaluatorService.protectiveOrder(rules, held, bd("10000"), BigDecimal.ONE, at).book)
        val teamHeld = held.copy(book = PaperBook.TEAM)
        // 보호 손절은 두 장부 모두에 거는 울타리라서 보유 종목의 장부를 따른다(ADR-0037 6절).
        assertEquals(PaperBook.TEAM, RuleEvaluatorService.protectiveOrder(rules, teamHeld, bd("10000"), BigDecimal.ONE, at).book)
        assertFailsWith<IllegalArgumentException> {
            RuleEvaluatorService.evaluate(
                rules,
                com.traid.trading.command.domain.vo
                    .MarketSnapshot(at, emptyMap(), emptySet(), BigDecimal("1400")),
                com.traid.trading.command.domain.vo
                    .RuleInputs(emptyList()),
                Portfolio(PaperBook.TEAM),
                at,
            )
        }
    }
}
