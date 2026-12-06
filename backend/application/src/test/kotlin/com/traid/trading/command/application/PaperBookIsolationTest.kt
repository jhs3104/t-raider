package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.PendingFxSettlement
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.RejectReason
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.TradingLimits
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-0037 1단계: 장부마다 한도를 따로 쓰고, 비상 정지는 두 장부에 같이 걸린다. */
class PaperBookIsolationTest {
    private val hynix = Symbol("000660")

    private fun refused(o: SubmitOutcome) = assertIs<SubmitOutcome.Refused>(o)

    private fun sent(o: SubmitOutcome) = assertIs<SubmitOutcome.Sent>(o)

    private fun today(rig: Rig) = DailyLedger.dateOf(rig.clock.instant())

    private fun fillAll(rig: Rig) {
        rig.paper.pollFills().forEach { rig.fills.apply(it) }
    }

    @Test
    fun aDailyLossInOneBookDoesNotHaltBuysInTheOther() {
        val teamLost = Rig()
        teamLost.store.ledgers.save(DailyLedger(PaperBook.TEAM, today(teamLost), realizedPnlKrw = bd("-30000")))
        sent(teamLost.gateway.submit(teamLost.intent(book = PaperBook.RULES)))
        assertEquals(RejectReason.DAILY_LOSS, refused(teamLost.gateway.submit(teamLost.intent(book = PaperBook.TEAM))).reason)

        val rulesLost = Rig()
        rulesLost.store.ledgers.save(DailyLedger(PaperBook.RULES, today(rulesLost), realizedPnlKrw = bd("-30000")))
        sent(rulesLost.gateway.submit(rulesLost.intent(book = PaperBook.TEAM)))
        assertEquals(RejectReason.DAILY_LOSS, refused(rulesLost.gateway.submit(rulesLost.intent(book = PaperBook.RULES))).reason)
    }

    @Test
    fun ordersOfOneBookDoNotUseTheOtherBooksOrdersPerDay() {
        val rig = Rig(limits = TradingLimits(maxOrdersPerDay = 2))
        repeat(2) { sent(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 1))) }
        assertEquals(RejectReason.ORDER_COUNT, refused(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 1))).reason)
        sent(rig.gateway.submit(rig.intent(book = PaperBook.RULES, qty = 1)))
        assertEquals(
            2,
            rig.store.ledgers
                .get(PaperBook.TEAM, today(rig))
                .ordersSubmitted,
        )
        assertEquals(
            1,
            rig.store.ledgers
                .get(PaperBook.RULES, today(rig))
                .ordersSubmitted,
        )

        val other = Rig(limits = TradingLimits(maxOrdersPerDay = 1))
        sent(other.gateway.submit(other.intent(book = PaperBook.RULES, qty = 1)))
        assertEquals(RejectReason.ORDER_COUNT, refused(other.gateway.submit(other.intent(book = PaperBook.RULES, qty = 1))).reason)
        sent(other.gateway.submit(other.intent(book = PaperBook.TEAM, qty = 1)))
    }

    @Test
    fun holdingsAndSymbolAmountAreCountedPerBook() {
        val rig = Rig(limits = TradingLimits(maxHoldings = 1, perSymbolMaxKrw = bd("100000")))
        sent(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 9)))
        assertEquals(
            RejectReason.MAX_HOLDINGS,
            refused(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 1, symbol = hynix))).reason,
        )
        assertEquals(RejectReason.SYMBOL_MAX_AMOUNT, refused(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 2))).reason)
        sent(rig.gateway.submit(rig.intent(book = PaperBook.RULES, qty = 9)))
        assertEquals(
            RejectReason.MAX_HOLDINGS,
            refused(rig.gateway.submit(rig.intent(book = PaperBook.RULES, qty = 1, symbol = hynix))).reason,
        )
    }

    @Test
    fun anUnsettledFxLossHaltsBuysOnlyInItsBook() {
        val rig = Rig()
        rig.store.pendingFx.save(
            PendingFxSettlement(
                PaperBook.TEAM,
                OrderId("us-1"),
                Symbol("AAPL"),
                Market.US,
                rig.clock.instant(),
                bd("-10"),
                bd("0.1"),
                null,
            ),
        )
        sent(rig.gateway.submit(rig.intent(book = PaperBook.RULES)))
        assertEquals(RejectReason.DAILY_LOSS, refused(rig.gateway.submit(rig.intent(book = PaperBook.TEAM))).reason)
    }

    @Test
    fun theKillSwitchStopsBothBooks() {
        val rig = Rig()
        rig.killed = true
        PaperBook.entries.forEach { assertEquals(RejectReason.KILL_SWITCH, refused(rig.gateway.submit(rig.intent(book = it))).reason) }
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun theSameSymbolIsHeldSeparatelyInEachBook() {
        val rig = Rig()
        sent(rig.gateway.submit(rig.intent(book = PaperBook.RULES, qty = 5)))
        sent(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 3)))
        fillAll(rig)
        assertEquals(5, assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG)).quantity)
        assertEquals(3, assertNotNull(rig.store.positions.find(PaperBook.TEAM, SAMSUNG)).quantity)
        assertEquals(
            mapOf(PaperBook.RULES to 5, PaperBook.TEAM to 3),
            rig.paper.positions().associate { it.book to it.quantity },
        )
        assertEquals(
            RejectReason.SELL_EXCEEDS_POSITION,
            refused(rig.gateway.submit(rig.intent(Side.SELL, qty = 4, limit = "10000", book = PaperBook.TEAM))).reason,
        )
        val direct =
            rig.paper.submit(
                BrokerOrderRequest(PaperBook.TEAM, OrderId("x-1"), SAMSUNG, Market.KR, Side.SELL, 4, bd("10000"), OrderKind.EXIT),
            )
        assertIs<BrokerSubmitResult.Rejected>(direct)
    }

    @Test
    fun fillsBookIntoTheLedgerAndTradesOfTheirOwnBook() {
        val rig = Rig()
        sent(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 5)))
        fillAll(rig)
        sent(rig.gateway.submit(rig.intent(Side.SELL, qty = 5, limit = "9000", last = "9000", book = PaperBook.TEAM)))
        fillAll(rig)
        assertNull(rig.store.positions.find(PaperBook.TEAM, SAMSUNG))
        assertEquals(
            1,
            rig.store.trades
                .findAll(PaperBook.TEAM)
                .size,
        )
        assertTrue(
            rig.store.trades
                .findAll(PaperBook.RULES)
                .isEmpty(),
        )
        assertTrue(
            rig.store.ledgers
                .get(PaperBook.TEAM, today(rig))
                .realizedPnlKrw
                .signum() < 0,
        )
        assertEquals(
            0,
            rig.store.ledgers
                .get(PaperBook.RULES, today(rig))
                .realizedPnlKrw
                .signum(),
        )
    }

    @Test
    fun startupReconcileComparesPositionsBookByBook() {
        val rig = Rig()
        sent(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 3)))
        fillAll(rig)
        val team = assertNotNull(rig.store.positions.find(PaperBook.TEAM, SAMSUNG))
        rig.store.positions.save(team.copy(book = PaperBook.RULES))
        val report = ReconcileOnStartup(rig.broker, rig.store.orders, rig.store.positions).run()
        assertEquals(listOf<Mismatch>(Mismatch.PositionOnlyInStore(PaperBook.RULES, SAMSUNG, 3)), report.mismatches)
    }

    @Test
    fun closingAPositionCancelsOnlyTheSellOrdersOfItsOwnBook() {
        val rig = Rig()
        sent(rig.gateway.submit(rig.intent(book = PaperBook.RULES, qty = 5)))
        sent(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 3)))
        fillAll(rig)
        val rulesStop =
            sent(rig.gateway.submit(rig.intent(Side.SELL, OrderKind.PROTECTIVE, qty = 5, limit = "9500", book = PaperBook.RULES)))
        val teamStop = sent(rig.gateway.submit(rig.intent(Side.SELL, OrderKind.PROTECTIVE, qty = 3, limit = "9500", book = PaperBook.TEAM)))
        sent(rig.gateway.submit(rig.intent(Side.SELL, qty = 5, limit = "10000", book = PaperBook.RULES)))
        rig.paper
            .pollFills()
            .filter { it.side == Side.SELL }
            .forEach { rig.fills.apply(it) }
        assertNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(
            OrderStatus.CANCELLED,
            rig.store.orders
                .find(rulesStop.order.id)!!
                .status,
        )
        assertEquals(
            OrderStatus.SUBMITTED,
            rig.store.orders
                .find(teamStop.order.id)!!
                .status,
        )
        assertEquals(3, assertNotNull(rig.store.positions.find(PaperBook.TEAM, SAMSUNG)).quantity)
    }
}
