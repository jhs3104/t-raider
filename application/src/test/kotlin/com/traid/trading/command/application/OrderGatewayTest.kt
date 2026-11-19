package com.traid.trading.command.application

import com.traid.trading.command.domain.DailyLedger
import com.traid.trading.command.domain.OrderKind
import com.traid.trading.command.domain.OrderStatus
import com.traid.trading.command.domain.RejectReason
import com.traid.trading.command.domain.Side
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OrderGatewayTest {
    private fun refused(o: SubmitOutcome) = assertIs<SubmitOutcome.Refused>(o)

    @Test
    fun killSwitchOnMeansBrokerNeverSeesAnOrder() {
        val rig = Rig()
        rig.killed = true
        val o = refused(rig.gateway.submit(rig.intent()))
        assertEquals(RejectReason.KILL_SWITCH, o.reason)
        assertTrue(rig.broker.submits.isEmpty())
        // 거절도 사유와 함께 기록한다.
        val stored = assertNotNull(rig.store.orders.find(o.order.id))
        assertEquals(OrderStatus.REJECTED, stored.status)
        assertTrue(stored.reason!!.contains("KILL_SWITCH"))
    }

    @Test
    fun killSwitchOnBlocksEveryKindOfOrder() {
        val rig = Rig()
        rig.killed = true
        listOf(
            rig.intent(Side.BUY),
            rig.intent(Side.SELL),
            rig.intent(Side.SELL, OrderKind.PROTECTIVE, limit = "9500"),
        ).forEach { refused(rig.gateway.submit(it)) }
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun unreadableKillSwitchCountsAsStopped() {
        val rig = Rig()
        rig.killSwitchBroken = true
        refused(rig.gateway.submit(rig.intent()))
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun priceBandRejectionNeverReachesBroker() {
        val rig = Rig()
        val o = refused(rig.gateway.submit(rig.intent(limit = "10300")))
        assertEquals(RejectReason.PRICE_BAND, o.reason)
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun dailyLossLimitStopsBuysButNotSells() {
        val rig = Rig()
        rig.store.ledgers.save(DailyLedger(DailyLedger.dateOf(rig.clock.instant()), realizedPnlKrw = bd("-30000")))
        assertEquals(RejectReason.DAILY_LOSS, refused(rig.gateway.submit(rig.intent())).reason)
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun orderCountLimitStopsBuys() {
        val rig = Rig()
        rig.store.ledgers.save(DailyLedger(DailyLedger.dateOf(rig.clock.instant()), ordersSubmitted = 10))
        assertEquals(RejectReason.ORDER_COUNT, refused(rig.gateway.submit(rig.intent())).reason)
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun amountLimitRejectsOversizedOrder() {
        val rig = Rig()
        assertEquals(RejectReason.SYMBOL_MAX_AMOUNT, refused(rig.gateway.submit(rig.intent(qty = 51))).reason)
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun sellWithoutPositionIsRefused() {
        val rig = Rig()
        assertEquals(RejectReason.SELL_EXCEEDS_POSITION, refused(rig.gateway.submit(rig.intent(Side.SELL, limit = "9950"))).reason)
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun approvedOrderGoesOutOnceAndStoresDecisionRecord() {
        val rig = Rig()
        rig.price("10000")
        val o = assertIs<SubmitOutcome.Sent>(rig.gateway.submit(rig.intent()))
        assertEquals(1, rig.broker.submits.size)
        assertEquals(o.order.id, rig.broker.submits[0].orderId)
        val stored = assertNotNull(rig.store.orders.find(o.order.id))
        assertEquals(OrderStatus.SUBMITTED, stored.status)
        assertEquals("v", stored.inputSnapshot.values["k"])
        assertEquals(listOf("j1"), stored.inputSnapshot.judgmentIds)
        assertEquals(0, stored.limitsState.ordersToday)
        assertEquals(
            1,
            rig.store.ledgers
                .get(DailyLedger.dateOf(rig.clock.instant()))
                .ordersSubmitted,
        )
    }

    @Test
    fun timeoutLeavesUnknownAndIsNeverRetried() {
        val rig = Rig()
        rig.broker.mode = SpyMode.TIMEOUT_LOST
        val o = assertIs<SubmitOutcome.Unknown>(rig.gateway.submit(rig.intent()))
        assertEquals(
            OrderStatus.UNKNOWN,
            rig.store.orders
                .find(o.order.id)
                ?.status,
        )
        assertEquals(1, rig.broker.submits.size)
        rig.cycle.run()
        rig.cycle.run()
        assertEquals(1, rig.broker.submits.size) // 맹목적 재시도 없음
    }

    @Test
    fun brokerExceptionIsTreatedAsUnknownNotRetried() {
        val rig = Rig()
        rig.broker.mode = SpyMode.THROW
        assertIs<SubmitOutcome.Unknown>(rig.gateway.submit(rig.intent()))
        assertEquals(1, rig.broker.submits.size)
    }

    @Test
    fun brokerRejectionIsRecorded() {
        val rig = Rig()
        rig.broker.mode = SpyMode.REJECT
        val o = assertIs<SubmitOutcome.BrokerRejected>(rig.gateway.submit(rig.intent()))
        assertEquals(
            OrderStatus.REJECTED,
            rig.store.orders
                .find(o.order.id)
                ?.status,
        )
        assertEquals("insufficient funds", o.order.reason)
    }

    @Test
    fun entryWithoutAFreshQuoteIsRefused() {
        val rig = Rig()
        val intent = rig.intent()
        rig.quotes.prices.clear() // 시세가 없다
        val o = refused(rig.gateway.submit(intent))
        assertEquals(RejectReason.QUOTE_STALE, o.reason)
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun exitProceedsOnTheLastKnownPriceAndRecordsTheStaleness() {
        val rig = Rig()
        rig.enter()
        rig.quotes.prices.clear()
        val exit =
            rig.intent(Side.SELL, OrderKind.EXIT, qty = 10, limit = "99.5", last = "100").let {
                rig.quotes.prices.clear()
                it
            }
        val sent =
            assertIs<SubmitOutcome.Sent>(
                rig.gateway.submit(exit.copy(symbol = com.traid.trading.command.application.SAMSUNG, quantity = 10)),
            )
        assertTrue(sent.order.limitsState.quoteStale)
    }

    @Test
    fun pauseEntriesRefusesBuysButAllowsSells() {
        val rig = Rig()
        rig.enter()
        rig.killed = true
        rig.pauseOnly = true
        assertEquals(RejectReason.KILL_SWITCH, refused(rig.gateway.submit(rig.intent(Side.BUY))).reason)
        assertIs<SubmitOutcome.Sent>(
            rig.gateway.submit(
                rig
                    .intent(
                        Side.SELL,
                        OrderKind.EXIT,
                        qty = 5,
                        limit = "9950",
                        last = "10000",
                    ).copy(quantity = 5, limitPrice = bd("105"), lastPrice = bd("105"))
                    .also {
                        rig.quotes.prices[SAMSUNG] =
                            bd("105")
                    },
            ),
        )
    }
}
