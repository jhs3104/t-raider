package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.RejectReason
import com.traid.trading.command.domain.vo.Side
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 환율을 전혀 모를 때의 미국 종목 처리 (B5): 청산은 평가하고, 보호 주문 체결은 현지 통화로 기록하고, 원화는 환율이 올 때 한 번만 확정한다. */
class FxPendingTest {
    private val aapl = Symbol("AAPL")

    /** 2026-11-19(목) 10:00 미국 동부 시간: 미국 정규장이 열려 있다. */
    private fun usRig() = Rig(start = Instant.parse("2026-11-19T15:00:00Z"))

    private fun Rig.holdAapl() {
        val entry =
            intent(Side.BUY, OrderKind.ENTRY, qty = 1, limit = "100", last = "100", symbol = aapl).copy(market = Market.US)
        assertIs<SubmitOutcome.Sent>(gateway.submit(entry))
        paper.pollFills().forEach { fills.apply(it) }
        assertNotNull(store.positions.find(aapl))
    }

    @Test
    fun anExitIsEvaluatedAndSentEvenWhenThereIsNoExchangeRateAtAll() {
        val rig = usRig()
        rig.holdAapl()
        rig.quotes.fxFails = true
        rig.price("111", aapl) // 익절 +10% 넘음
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
        rig.cycle.run() // 보호 주문
        rig.quotes.fxFails = true
        rig.price("90", aapl) // 손절 발동
        rig.cycle.run() // 체결을 가져온다

        // 체결은 기록됐다: 포지션이 닫혔다. 원화는 아직 모른다.
        assertNull(rig.store.positions.find(aapl))
        assertEquals(
            OrderStatus.FILLED,
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.PROTECTIVE }
                .status,
        )
        assertTrue(
            rig.store.trades
                .findAll()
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
                .get(DailyLedger.dateOf(rig.clock.instant()))
                .realizedPnlKrw,
        )
        assertTrue(
            rig.store.status
                .find()!!
                .alerts
                .any { it.contains("exchange rate") },
        )

        // 환율이 돌아오면 한 번만 확정한다.
        rig.quotes.fxFails = false
        rig.quotes.fx = bd("1400")
        rig.cycle.run()
        val expected = pending.realizedNative.multiply(bd("1400"))
        assertEquals(
            0,
            expected.compareTo(
                rig.store.trades
                    .findAll()
                    .single()
                    .netPnlKrw,
            ),
        )
        assertEquals(
            0,
            expected.compareTo(
                rig.store.ledgers
                    .get(pending.ledgerDate)
                    .realizedPnlKrw,
            ),
        )
        assertTrue(
            rig.store.pendingFx
                .findAll()
                .isEmpty(),
        )

        // 멱등: 다시 돌려도 바뀌지 않는다.
        rig.quotes.fx = bd("1500")
        rig.cycle.run()
        rig.cycle.run()
        assertEquals(
            1,
            rig.store.trades
                .findAll()
                .size,
        )
        assertEquals(
            0,
            expected.compareTo(
                rig.store.ledgers
                    .get(pending.ledgerDate)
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
        // 환율이 없는 동안은 신선한 환율이 없어서 거절된다.
        assertEquals(RejectReason.QUOTE_STALE, assertIs<SubmitOutcome.Refused>(rig.gateway.submit(buy)).reason)

        // 환율이 돌아왔지만 아직 확정 전이다. 손실이 얼마인지 원화로 모르므로 하루 손실 한도는 닫힌 쪽으로 실패한다.
        rig.quotes.fxFails = false
        rig.quotes.fx = bd("1400")
        val refused = assertIs<SubmitOutcome.Refused>(rig.gateway.submit(buy))
        assertEquals(RejectReason.DAILY_LOSS, refused.reason)
        assertTrue(
            rig.store.pendingFx
                .unsettled()
                .hasLoss,
        )

        rig.cycle.run() // 확정한다. 손실이 작아서 한도에 닿지 않는다.
        assertTrue(
            rig.store.pendingFx
                .findAll()
                .isEmpty(),
        )
        assertIs<SubmitOutcome.Sent>(rig.gateway.submit(buy))
    }

    /** 읽은 목록을 고정해서 돌려주는 저장소. 두 확정기가 같은 목록을 읽은 상황을 만든다. */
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
        assertEquals(0, b.settle()) // 같은 목록을 읽었지만 줄은 이미 지워졌다
        assertEquals(
            1,
            rig.store.trades
                .findAll()
                .size,
        )
        val krw =
            rig.store.trades
                .findAll()
                .single()
                .netPnlKrw
        assertEquals(
            0,
            krw.compareTo(
                rig.store.ledgers
                    .get(seen.single().ledgerDate)
                    .realizedPnlKrw,
            ),
        )
        // 어떤 환율을 언제 받은 값으로 확정했는지 남는다.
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
