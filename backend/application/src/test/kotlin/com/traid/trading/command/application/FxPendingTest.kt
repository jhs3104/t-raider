package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.RejectReason
import com.traid.trading.command.domain.vo.Side
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FxPendingTest {
    private val aapl = Symbol("AAPL")

    private fun usRig() = Rig(start = Instant.parse("2026-11-19T15:00:00Z"))

    private fun Rig.holdAapl() {
        val entry =
            intent(Side.BUY, OrderKind.ENTRY, qty = 1, limit = "100", last = "100", symbol = aapl).copy(market = Market.US)
        assertIs<SubmitOutcome.Sent>(gateway.submit(entry))
        paper.pollFills().forEach { fills.apply(it) }
        assertNotNull(store.positions.find(PaperBook.RULES, aapl))
    }

    @Test
    fun anExitIsEvaluatedAndSentEvenWhenThereIsNoExchangeRateAtAll() {
        val rig = usRig()
        rig.holdAapl()
        rig.quotes.fxFails = true
        rig.price("111", aapl)
        val report = rig.cycle.run()
        val exit =
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.EXIT && it.symbol == aapl }
        assertEquals(OrderStatus.SUBMITTED, exit.status, "$report")
        assertTrue(exit.limitsState.fxMissing)
        assertNull(exit.limitsState.symbolExposureKrw)
    }

    @Test
    fun aProtectiveFillIsBookedInNativeCurrencyAndSettledOnceWhenTheRateArrives() {
        val rig = usRig()
        rig.holdAapl()
        rig.cycle.run()
        rig.quotes.fxFails = true
        rig.price("90", aapl)
        rig.cycle.run()

        assertNull(rig.store.positions.find(PaperBook.RULES, aapl))
        assertEquals(
            OrderStatus.FILLED,
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.PROTECTIVE }
                .status,
        )
        assertTrue(
            rig.store.trades
                .findAll(PaperBook.RULES)
                .isEmpty(),
        )
        val pending =
            rig.store.pendingFx
                .findAll()
                .single()
        assertTrue(pending.realizedNative.signum() < 0)
        assertEquals(
            bd("0"),
            rig.store.ledgers
                .get(PaperBook.RULES, DailyLedger.dateOf(rig.clock.instant()))
                .realizedPnlKrw,
        )
        assertTrue(
            rig.store.status
                .find()!!
                .alerts
                .any { it.contains("exchange rate") },
        )

        rig.quotes.fxFails = false
        rig.quotes.fx = bd("1400")
        rig.cycle.run()
        val expected = pending.realizedNative.multiply(bd("1400"))
        assertEquals(
            0,
            expected.compareTo(
                rig.store.trades
                    .findAll(PaperBook.RULES)
                    .single()
                    .netPnlKrw,
            ),
        )
        assertEquals(
            0,
            expected.compareTo(
                rig.store.ledgers
                    .get(PaperBook.RULES, pending.ledgerDate)
                    .realizedPnlKrw,
            ),
        )
        assertTrue(
            rig.store.pendingFx
                .findAll()
                .isEmpty(),
        )

        rig.quotes.fx = bd("1500")
        rig.cycle.run()
        rig.cycle.run()
        assertEquals(
            1,
            rig.store.trades
                .findAll(PaperBook.RULES)
                .size,
        )
        assertEquals(
            0,
            expected.compareTo(
                rig.store.ledgers
                    .get(PaperBook.RULES, pending.ledgerDate)
                    .realizedPnlKrw,
            ),
        )
    }

    @Test
    fun whileAKrwLossIsPendingNewBuysAreRefusedAndTheyOpenAgainAfterSettling() {
        val rig = usRig()
        rig.holdAapl()
        rig.cycle.run()
        rig.quotes.fxFails = true
        rig.price("90", aapl)
        rig.cycle.run()
        assertNotNull(
            rig.store.pendingFx
                .findAll()
                .singleOrNull(),
        )

        val other = Symbol("MSFT")
        val buy = rig.intent(Side.BUY, OrderKind.ENTRY, qty = 1, limit = "100", last = "100", symbol = other).copy(market = Market.US)
        assertEquals(RejectReason.QUOTE_STALE, assertIs<SubmitOutcome.Refused>(rig.gateway.submit(buy)).reason)

        rig.quotes.fxFails = false
        rig.quotes.fx = bd("1400")
        val refused = assertIs<SubmitOutcome.Refused>(rig.gateway.submit(buy))
        assertEquals(RejectReason.DAILY_LOSS, refused.reason)
        assertTrue(
            rig.store.pendingFx
                .unsettled(PaperBook.RULES)
                .hasLoss,
        )

        rig.cycle.run()
        assertTrue(
            rig.store.pendingFx
                .findAll()
                .isEmpty(),
        )
        assertIs<SubmitOutcome.Sent>(rig.gateway.submit(buy))
    }

    private class StaleList(
        private val delegate: com.traid.trading.command.domain.repository.PendingFxRepository,
        private val snapshot: List<com.traid.trading.command.domain.entity.PendingFxSettlement>,
    ) : com.traid.trading.command.domain.repository.PendingFxRepository by delegate {
        override fun findAll() = snapshot
    }

    @Test
    fun twoSettlersBookAPendingFillExactlyOnce() {
        val rig = usRig()
        rig.holdAapl()
        rig.cycle.run()
        rig.quotes.fxFails = true
        rig.price("90", aapl)
        rig.cycle.run()
        val seen = rig.store.pendingFx.findAll()
        assertEquals(1, seen.size)
        rig.quotes.fxFails = false
        rig.quotes.fx = bd("1400")
        val a = FxSettler(StaleList(rig.store.pendingFx, seen), rig.quotes, rig.store.ledgers, rig.store.trades, rig.clock)
        val b = FxSettler(StaleList(rig.store.pendingFx, seen), rig.quotes, rig.store.ledgers, rig.store.trades, rig.clock)
        assertEquals(1, a.settle())
        assertEquals(0, b.settle())
        assertEquals(
            1,
            rig.store.trades
                .findAll(PaperBook.RULES)
                .size,
        )
        val krw =
            rig.store.trades
                .findAll(PaperBook.RULES)
                .single()
                .netPnlKrw
        assertEquals(
            0,
            krw.compareTo(
                rig.store.ledgers
                    .get(PaperBook.RULES, seen.single().ledgerDate)
                    .realizedPnlKrw,
            ),
        )
        val record =
            rig.store.pendingFx.settled
                .single()
        assertEquals(0, bd("1400").compareTo(record.rate))
        assertEquals(rig.clock.instant(), record.rateAt)
    }

    @Test
    fun aStaleRateDoesNotSettleAnything() {
        val rig = usRig()
        rig.holdAapl()
        rig.cycle.run()
        rig.quotes.fxFails = true
        rig.price("90", aapl)
        rig.cycle.run()
        rig.quotes.fxFails = false
        rig.quotes.fxAt = rig.clock.now.minusSeconds(3600)
        assertEquals(0, rig.fxSettler.settle())
        assertEquals(
            1,
            rig.store.pendingFx
                .findAll()
                .size,
        )
    }
}
