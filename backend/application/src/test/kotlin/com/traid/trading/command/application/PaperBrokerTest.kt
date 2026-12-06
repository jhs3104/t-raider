package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.CostAssumptions
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Side
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PaperBrokerTest {
    private val clock = SteppingClock(Instant.parse("2026-11-19T01:00:00Z"))
    private val quotes = FakeQuotes().also { it.clock = clock }
    private val broker = PaperBroker(quotes, CostAssumptions(), clock)

    private fun req(
        id: String,
        side: Side,
        limit: String,
        qty: Int = 10,
        kind: OrderKind = if (side == Side.BUY) OrderKind.ENTRY else OrderKind.EXIT,
        symbol: Symbol = SAMSUNG,
        market: Market = Market.KR,
    ) = BrokerOrderRequest(PaperBook.RULES, OrderId(id), symbol, market, side, qty, bd(limit), kind)

    private fun hold(qty: Int = 10) {
        quotes.prices[SAMSUNG] = bd("100")
        broker.submit(req("seed", Side.BUY, "100", qty))
        broker.pollFills()
    }

    @Test
    fun buyFillsOnlyWhenLastAtOrBelowLimit() {
        quotes.prices[SAMSUNG] = bd("101")
        broker.submit(req("b1", Side.BUY, "100"))
        assertTrue(broker.pollFills().isEmpty())
        assertEquals(1, broker.openOrders().size)
        quotes.prices[SAMSUNG] = bd("100")
        val fills = broker.pollFills()
        assertEquals(1, fills.size)
        assertEquals(0, bd("100").compareTo(fills[0].price))
        assertTrue(broker.openOrders().isEmpty())
    }

    @Test
    fun buyFillsAtLastPriceWhenBelowLimit() {
        quotes.prices[SAMSUNG] = bd("98")
        broker.submit(req("b1", Side.BUY, "100"))
        assertEquals(0, bd("98").compareTo(broker.pollFills().single().price))
    }

    @Test
    fun sellFillsOnlyWhenLastAtOrAboveLimit() {
        hold()
        quotes.prices[SAMSUNG] = bd("109")
        broker.submit(req("s1", Side.SELL, "110"))
        assertTrue(broker.pollFills().isEmpty())
        quotes.prices[SAMSUNG] = bd("110")
        assertEquals(1, broker.pollFills().size)
        assertTrue(broker.positions().isEmpty())
    }

    @Test
    fun fillsAreWholeAndMarkedOptimistic() {
        quotes.prices[SAMSUNG] = bd("100")
        broker.submit(req("b1", Side.BUY, "100", qty = 7))
        val f = broker.pollFills().single()
        assertEquals(7, f.quantity)
        assertTrue(f.optimistic)
        assertEquals(7, broker.positions().single().quantity)
    }

    @Test
    fun costAssumptionAppliedPerSideKr() {
        quotes.prices[SAMSUNG] = bd("10000")
        broker.submit(req("b1", Side.BUY, "10000", qty = 10))
        // 왕복 0.3% -> 한쪽 0.15% of 100,000
        assertEquals(0, bd("150").compareTo(broker.pollFills().single().fee))
    }

    @Test
    fun costAssumptionUsIsHigherAndConfigurable() {
        val aapl = Symbol("AAPL")
        quotes.prices[aapl] = bd("200")
        broker.submit(req("u1", Side.BUY, "200", qty = 10, symbol = aapl, market = Market.US))
        assertEquals(0, bd("5").compareTo(broker.pollFills().single().fee)) // 0.25% of 2000

        val custom = PaperBroker(quotes, CostAssumptions(bd("1"), bd("2")), clock)
        quotes.prices[SAMSUNG] = bd("100")
        custom.submit(req("k1", Side.BUY, "100"))
        assertEquals(0, bd("5").compareTo(custom.pollFills().single().fee)) // 0.5% of 1000
    }

    @Test
    fun submitIsIdempotentOnOrderId() {
        quotes.prices[SAMSUNG] = bd("100")
        assertEquals(BrokerSubmitResult.Accepted, broker.submit(req("b1", Side.BUY, "100")))
        assertEquals(BrokerSubmitResult.Accepted, broker.submit(req("b1", Side.BUY, "100")))
        assertEquals(1, broker.pollFills().size)
        assertEquals(10, broker.positions().single().quantity)
    }

    @Test
    fun rejectsSellBeyondPositionAndBadOrders() {
        assertIs<BrokerSubmitResult.Rejected>(broker.submit(req("s1", Side.SELL, "100")))
        assertIs<BrokerSubmitResult.Rejected>(broker.submit(req("b0", Side.BUY, "100", qty = 0)))
        assertIs<BrokerSubmitResult.Rejected>(broker.submit(req("b1", Side.BUY, "0")))
        assertIs<BrokerSubmitResult.Rejected>(broker.submit(req("p1", Side.BUY, "90", kind = OrderKind.PROTECTIVE)))
    }

    @Test
    fun protectiveStopTriggersWhenLastFallsToStop() {
        hold()
        broker.submit(req("p1", Side.SELL, "95", kind = OrderKind.PROTECTIVE))
        quotes.prices[SAMSUNG] = bd("95.5")
        assertTrue(broker.pollFills().isEmpty())
        quotes.prices[SAMSUNG] = bd("94")
        val f = broker.pollFills().single()
        assertEquals(0, bd("94").compareTo(f.price))
        assertTrue(broker.positions().isEmpty())
    }

    @Test
    fun secondSellAfterPositionClosedIsCancelledNotDoubleSold() {
        hold()
        broker.submit(req("p1", Side.SELL, "95", kind = OrderKind.PROTECTIVE))
        broker.submit(req("x1", Side.SELL, "93"))
        quotes.prices[SAMSUNG] = bd("94")
        val fills = broker.pollFills()
        assertEquals(listOf(OrderId("p1")), fills.map { it.orderId })
        assertEquals(BrokerOrderStatus.CANCELLED, broker.find(OrderId("x1")).state()?.status)
        assertTrue(broker.positions().isEmpty())
    }

    @Test
    fun cancelWorksOnlyOnOpenOrders() {
        quotes.prices[SAMSUNG] = bd("200")
        broker.submit(req("b1", Side.BUY, "100"))
        assertEquals(BrokerCancelResult.Cancelled, broker.cancel(OrderId("b1")))
        assertIs<BrokerCancelResult.NotCancellable>(broker.cancel(OrderId("b1")))
        assertIs<BrokerCancelResult.NotCancellable>(broker.cancel(OrderId("nope")))
        quotes.prices[SAMSUNG] = bd("100")
        assertTrue(broker.pollFills().isEmpty())
        quotes.prices[SAMSUNG] = bd("100")
        broker.submit(req("b2", Side.BUY, "100"))
        broker.pollFills()
        assertIs<BrokerCancelResult.NotCancellable>(broker.cancel(OrderId("b2")))
    }

    @Test
    fun noFillsOutsideSession() {
        val closed = PaperBroker(quotes, CostAssumptions(), clock) { _, _ -> false }
        quotes.prices[SAMSUNG] = bd("100")
        closed.submit(req("b1", Side.BUY, "100"))
        assertTrue(closed.pollFills().isEmpty())
    }

    @Test
    fun findKnowsFilledAndUnknownOrders() {
        quotes.prices[SAMSUNG] = bd("100")
        broker.submit(req("b1", Side.BUY, "100"))
        broker.pollFills()
        assertEquals(BrokerOrderStatus.FILLED, broker.find(OrderId("b1")).state()?.status)
        assertEquals(BrokerLookup.NotFound, broker.find(OrderId("zzz")))
    }

    @Test
    fun noQuoteNoFill() {
        broker.submit(req("b1", Side.BUY, "100"))
        assertTrue(broker.pollFills().isEmpty())
    }
}
