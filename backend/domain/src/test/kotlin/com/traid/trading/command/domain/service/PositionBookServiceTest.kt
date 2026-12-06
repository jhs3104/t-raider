package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.vo.Fill
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.UnsettledFx
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PositionBookServiceTest {
    private val t0 = Instant.parse("2026-11-19T01:00:00Z")
    private val sym = Symbol("005930")

    private fun bd(s: String) = BigDecimal(s)

    private fun order(
        side: Side,
        rule: String,
    ): Order {
        val intent =
            OrderIntent(
                PaperBook.RULES,
                rule,
                if (side == Side.BUY) OrderKind.ENTRY else OrderKind.EXIT,
                sym,
                Market.KR,
                side,
                10,
                bd("100"),
                bd("100"),
                bd("1000"),
                InputSnapshot(t0, emptyMap()),
            )
        val st =
            LimitCheckService.stateOf(
                intent,
                Portfolio(PaperBook.RULES),
                DailyLedger(PaperBook.RULES, LocalDate.of(2026, 11, 19)),
                TradingLimits(),
                java.math.BigDecimal.ONE,
                UnsettledFx.NONE,
            )
        return Order.create(intent, OrderId("o-$rule"), st, t0)
    }

    private fun fill(
        side: Side,
        qty: Int,
        price: String,
        fee: String,
    ) = Fill("f", OrderId("x"), sym, Market.KR, side, qty, bd(price), bd(fee), t0.plusSeconds(60), true)

    @Test
    fun buyOpensPosition() {
        val c = PositionBookService.apply(null, order(Side.BUY, "entry.judgment_sma"), fill(Side.BUY, 10, "100", "1.5"), BigDecimal.ONE)
        val p = assertNotNull(c.position)
        assertEquals(10, p.quantity)
        assertEquals(0, bd("100").compareTo(p.avgCost))
        assertEquals(0, bd("1.5").compareTo(p.entryFee))
        assertEquals("entry.judgment_sma", p.entryRuleId)
        assertEquals(0, BigDecimal.ZERO.compareTo(c.realizedNative))
    }

    @Test
    fun fullSellClosesTradeWithNetPnlAfterCosts() {
        val open =
            PositionBookService
                .apply(
                    null,
                    order(Side.BUY, "entry.judgment_sma"),
                    fill(Side.BUY, 10, "100", "1.5"),
                    BigDecimal.ONE,
                ).position
        val c = PositionBookService.apply(open, order(Side.SELL, "exit.take_profit"), fill(Side.SELL, 10, "110", "1.65"), BigDecimal.ONE)
        assertNull(c.position)
        val trade = assertNotNull(c.closedTrade)
        assertEquals(0, bd("96.85").compareTo(trade.netPnlKrw))
        assertEquals("exit.take_profit", trade.exitRuleId)
        assertEquals("entry.judgment_sma", trade.entryRuleId)
    }

    @Test
    fun fxConvertsTradePnl() {
        val open = PositionBookService.apply(null, order(Side.BUY, "e"), fill(Side.BUY, 10, "100", "0"), BigDecimal("1400")).position
        val c = PositionBookService.apply(open, order(Side.SELL, "x"), fill(Side.SELL, 10, "101", "0"), BigDecimal("1400"))
        assertEquals(0, bd("14000").compareTo(c.closedTrade?.netPnlKrw))
    }

    @Test
    fun addingToPositionAveragesCost() {
        val a = PositionBookService.apply(null, order(Side.BUY, "e"), fill(Side.BUY, 10, "100", "1"), BigDecimal.ONE).position
        val b = PositionBookService.apply(a, order(Side.BUY, "e"), fill(Side.BUY, 10, "110", "1"), BigDecimal.ONE).position
        assertEquals(20, b?.quantity)
        assertEquals(0, bd("105").compareTo(b?.avgCost))
    }

    @Test
    fun partialSellKeepsRemainderAndCarriesRealized() {
        val a = PositionBookService.apply(null, order(Side.BUY, "e"), fill(Side.BUY, 10, "100", "2"), BigDecimal.ONE).position
        val c = PositionBookService.apply(a, order(Side.SELL, "x"), fill(Side.SELL, 4, "110", "0"), BigDecimal.ONE)
        val p = assertNotNull(c.position)
        assertEquals(6, p.quantity)
        assertEquals(0, bd("1.2").compareTo(p.entryFee))
        assertEquals(0, bd("39.2").compareTo(c.realizedNative))
        assertNull(c.closedTrade)
    }

    @Test
    fun sellWithoutPositionOrBeyondHeldFails() {
        assertFailsWith<IllegalStateException> {
            PositionBookService.apply(
                null,
                order(Side.SELL, "x"),
                fill(Side.SELL, 1, "1", "0"),
                BigDecimal.ONE,
            )
        }
        val a = PositionBookService.apply(null, order(Side.BUY, "e"), fill(Side.BUY, 2, "100", "0"), BigDecimal.ONE).position
        assertFailsWith<IllegalStateException> {
            PositionBookService.apply(
                a,
                order(Side.SELL, "x"),
                fill(Side.SELL, 3, "1", "0"),
                BigDecimal.ONE,
            )
        }
    }
}
