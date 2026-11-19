package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.DailyLedger
import com.traid.trading.command.domain.JudgmentDirection
import com.traid.trading.command.domain.JudgmentSignal
import com.traid.trading.command.domain.OrderKind
import com.traid.trading.command.domain.OrderStatus
import com.traid.trading.command.domain.RuleEvaluator
import com.traid.trading.command.domain.RuleSet
import com.traid.trading.command.domain.Side
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunTradingCycleTest {
    private fun Rig.orders() = store.orders.all()

    private fun Rig.live() = orders().filter { it.status == OrderStatus.SUBMITTED || it.status == OrderStatus.UNKNOWN }

    @Test
    fun entryFillsAndCreatesPairedProtectiveStop() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        val first = rig.cycle.run()
        assertEquals(listOf("SENT"), first.intents.map { it.outcome })
        val entry = rig.orders().single()
        assertEquals(OrderKind.ENTRY, entry.kind)
        assertEquals("entry.judgment_sma", entry.ruleId)
        assertEquals(listOf("j1"), entry.inputSnapshot.judgmentIds)

        val second = rig.cycle.run()
        assertEquals(1, second.fillsApplied)
        val position = assertNotNull(rig.store.positions.find(SAMSUNG))
        assertEquals(2830, position.quantity)
        val stop = rig.orders().single { it.kind == OrderKind.PROTECTIVE_STOP }
        assertEquals(entry.id, stop.protects)
        assertEquals(position.quantity, stop.quantity)
        assertEquals(Side.SELL, stop.side)
        assertEquals(0, bd("100").compareTo(stop.limitPrice)) // 106 * 0.95 = 100.7 -> 내림
        assertEquals(OrderStatus.SUBMITTED, stop.status)
    }

    @Test
    fun noDuplicateProtectiveOrderOnLaterCycles() {
        val rig = Rig()
        rig.enter()
        rig.cycle.run()
        rig.cycle.run()
        assertEquals(1, rig.orders().count { it.kind == OrderKind.PROTECTIVE_STOP })
    }

    @Test
    fun sameJudgmentDoesNotBuyTwice() {
        val rig = Rig()
        rig.enter()
        // 청산해도 같은 판정(j1)으로는 다시 사지 않는다.
        rig.price("120")
        rig.cycle.run()
        rig.cycle.run()
        rig.cycle.run()
        assertEquals(1, rig.orders().count { it.kind == OrderKind.ENTRY })
    }

    @Test
    fun protectiveStopClosesPositionAndCancelsExitOrder() {
        val rig = Rig()
        rig.enter()
        rig.price("100.5") // 손절(-5%) 이하, 보호 주문 발동 가격(100) 위
        rig.cycle.run() // 청산 매도 제출
        assertEquals(RuleEvaluator.STOP_LOSS, rig.orders().single { it.kind == OrderKind.EXIT }.ruleId)
        rig.price("99.5") // 보호 주문과 청산 주문이 둘 다 발동 조건
        rig.cycle.run() // 보호 주문이 먼저 체결되고 청산 주문은 취소
        assertNull(rig.store.positions.find(SAMSUNG))
        assertTrue(rig.live().isEmpty(), "no live orders left: ${rig.live()}")
        assertEquals(
            1,
            rig.store.fills
                .findSince(Instant.EPOCH)
                .count { it.side == Side.SELL },
        )
        val exit = rig.orders().single { it.kind == OrderKind.EXIT }
        assertEquals(OrderStatus.CANCELLED, exit.status)
        assertEquals(
            RuleEvaluator.PROTECTIVE_STOP,
            rig.store.trades
                .findAll()
                .single()
                .exitRuleId,
        )
    }

    @Test
    fun exitFillCancelsProtectiveStop() {
        val rig = Rig()
        rig.enter()
        rig.price("118") // 익절(+10%)
        rig.cycle.run()
        rig.cycle.run()
        assertNull(rig.store.positions.find(SAMSUNG))
        val stop = rig.orders().single { it.kind == OrderKind.PROTECTIVE_STOP }
        assertEquals(OrderStatus.CANCELLED, stop.status)
        assertEquals(BrokerOrderStatus.CANCELLED, rig.paper.find(stop.id)?.status)
        assertTrue(rig.live().isEmpty())
        assertEquals(
            "exit.take_profit",
            rig.store.trades
                .findAll()
                .single()
                .exitRuleId,
        )
        assertTrue(
            rig.store.trades
                .findAll()
                .single()
                .netPnlKrw
                .signum() > 0,
        )
        assertTrue(rig.paper.positions().isEmpty())
    }

    @Test
    fun killSwitchStopsNewOrdersCancelsOpenOnesAndDoesNotAutoSell() {
        val rig = Rig()
        rig.enter()
        // 진입 주문 하나를 더 걸어 둔다(다른 종목이 아니라 체결되지 않는 가격으로).
        val other = com.traid.common.Symbol("000660")
        rig.watch += com.traid.common.Instrument(other, Market.KR, "SK하이닉스")
        rig.quotes.closes[other] = rig.quotes.closes.getValue(SAMSUNG)
        rig.price("20000", other)
        rig.judge("j2", symbol = other)
        rig.cycle.run()
        val pending = rig.orders().single { it.symbol == other }
        assertEquals(OrderStatus.SUBMITTED, pending.status)
        rig.price("30000", other) // 체결되지 않는 상태 유지(지정가 20,000 초과)
        rig.broker.submits.clear()

        rig.killed = true
        rig.price("101") // 보호 주문 발동 가격(100) 위. 악재 판정이 있어도 정지 중에는 자동으로 팔지 않는다.
        rig.judge("j3", symbol = SAMSUNG, direction = JudgmentDirection.NEGATIVE, p = "0.95")
        val report = rig.cycle.run()

        assertTrue(report.killSwitchStopped)
        assertTrue(rig.broker.submits.isEmpty(), "no orders while stopped")
        assertEquals(
            OrderStatus.CANCELLED,
            rig.store.orders
                .find(pending.id)
                ?.status,
        )
        assertTrue(rig.broker.cancels.contains(pending.id))
        assertNotNull(rig.store.positions.find(SAMSUNG)) // 자동 매도 없음
        assertTrue(rig.orders().none { it.kind == OrderKind.EXIT })
        // 보호 주문은 취소하지 않는다.
        val stop = rig.orders().single { it.kind == OrderKind.PROTECTIVE_STOP }
        assertEquals(OrderStatus.SUBMITTED, stop.status)
        assertTrue(
            rig.store.status
                .find()!!
                .killSwitch.stopped,
        )
    }

    @Test
    fun resumingAfterKillSwitchEvaluatesAgain() {
        val rig = Rig()
        rig.killed = true
        rig.price("106")
        rig.judge()
        rig.cycle.run()
        assertTrue(rig.orders().isEmpty())
        rig.killed = false
        rig.cycle.run()
        assertEquals(1, rig.orders().count { it.kind == OrderKind.ENTRY })
    }

    @Test
    fun staleInputsStopEntriesButExitsStillRun() {
        val rig = Rig()
        rig.enter()
        rig.clock.now = rig.clock.now.plus(Duration.ofHours(2)) // 12:00 KST. 판정은 낡았다.
        rig.price("100.5") // 손절(-5%) 이하, 보호 주문 발동 가격(100) 위
        rig.judge("fresh-but-old", at = rig.clock.now.minus(Duration.ofHours(2)), symbol = SAMSUNG)
        rig.cycle.run()
        val exit = rig.orders().single { it.kind == OrderKind.EXIT }
        assertEquals(RuleEvaluator.STOP_LOSS, exit.ruleId)
        assertEquals(1, rig.orders().count { it.kind == OrderKind.ENTRY })
    }

    @Test
    fun futureJudgmentLeakedByTheSourceIsIgnored() {
        val leaky = LeakySignals()
        val rig = Rig(signals = leaky)
        rig.price("106")
        leaky.all +=
            JudgmentSignal("future", SAMSUNG, Market.KR, JudgmentDirection.POSITIVE, bd("0.95"), "jev", rig.clock.now.plusSeconds(60))
        rig.cycle.run()
        assertTrue(rig.orders().isEmpty())
    }

    @Test
    fun oldAndNonActionableJudgmentsLeakedByTheSourceAreIgnored() {
        val leaky = LeakySignals()
        val rig = Rig(signals = leaky)
        rig.price("106")
        val base = JudgmentSignal("x", SAMSUNG, Market.KR, JudgmentDirection.POSITIVE, bd("0.95"), "jev", rig.clock.now.minusSeconds(60))
        leaky.all +=
            listOf(
                base.copy(id = "a", withheld = true),
                base.copy(id = "b", late = true),
                base.copy(id = "c", backfill = true),
                base.copy(id = "d", actionable = false),
            )
        rig.cycle.run()
        assertTrue(rig.orders().isEmpty())
    }

    @Test
    fun limitHitStopsEntriesButExitsStillGo() {
        val rig = Rig()
        rig.enter()
        rig.store.ledgers.save(DailyLedger(DailyLedger.dateOf(rig.clock.instant()), realizedPnlKrw = bd("-30000"), ordersSubmitted = 2))
        rig.price("100.5")
        rig.judge("j9", symbol = SAMSUNG)
        val report = rig.cycle.run()
        assertEquals(1, report.intents.count { it.ruleId == RuleEvaluator.STOP_LOSS && it.outcome == "SENT" })
    }

    @Test
    fun refusedEntryIsRecordedWithReason() {
        val rig =
            Rig(
                limits =
                    com.traid.trading.command.domain
                        .TradingLimits(maxOrdersPerDay = 1),
            )
        rig.price("106")
        rig.store.ledgers.save(DailyLedger(DailyLedger.dateOf(rig.clock.instant()), ordersSubmitted = 1))
        rig.judge()
        val report = rig.cycle.run()
        assertEquals(listOf("REFUSED"), report.intents.map { it.outcome })
        assertEquals("ORDER_COUNT", report.intents.single().detail)
        assertTrue(rig.broker.submits.isEmpty())
        assertEquals(OrderStatus.REJECTED, rig.orders().single().status)
    }

    @Test
    fun unknownOrderIsReconciledNotResent() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        rig.broker.mode = SpyMode.TIMEOUT_AFTER_DELIVERY
        rig.cycle.run()
        val order = rig.orders().single()
        assertEquals(OrderStatus.UNKNOWN, order.status)
        rig.broker.mode = SpyMode.NORMAL
        val report = rig.cycle.run() // 대사: 증권사에서 체결을 확인
        assertEquals(1, rig.broker.submits.count { it.kind == OrderKind.ENTRY }) // 재전송 없음
        assertEquals(
            OrderStatus.FILLED,
            rig.store.orders
                .find(order.id)
                ?.status,
        )
        assertTrue(report.fillsApplied + report.reconciled.size >= 1)
        assertNotNull(rig.store.positions.find(SAMSUNG))
    }

    @Test
    fun unknownOrderUnseenByBrokerStaysUnresolvedAndBlocksTheSymbol() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        rig.broker.mode = SpyMode.TIMEOUT_LOST
        rig.cycle.run()
        val id = rig.orders().single().id
        rig.broker.mode = SpyMode.NORMAL
        rig.judge("j2")
        val report = rig.cycle.run()
        assertEquals(listOf(id), report.unresolved)
        assertEquals(
            OrderStatus.UNKNOWN,
            rig.store.orders
                .find(id)
                ?.status,
        )
        assertEquals(1, rig.broker.submits.size) // 같은 종목에 새 주문도, 재전송도 없다
    }

    @Test
    fun staleEntryOrderIsCancelled() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        rig.cycle.run()
        rig.price("107") // 지정가(106) 위라서 체결되지 않는다
        val entry = rig.orders().single()
        rig.clock.now = rig.clock.now.plus(Duration.ofMinutes(31))
        rig.cycle.run()
        assertEquals(
            OrderStatus.CANCELLED,
            rig.store.orders
                .find(entry.id)
                ?.status,
        )
    }

    @Test
    fun brokerSideCancelIsPickedUpByReconciliation() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        rig.cycle.run()
        rig.price("107")
        val entry = rig.orders().single()
        rig.paper.cancel(entry.id) // 증권사 쪽에서 취소됨
        rig.cycle.run()
        assertEquals(
            OrderStatus.CANCELLED,
            rig.store.orders
                .find(entry.id)
                ?.status,
        )
    }

    @Test
    fun nothingIsEvaluatedOutsideTheSession() {
        val rig = Rig(start = Instant.parse("2026-11-19T07:00:00Z")) // 16:00 KST, 마감 후
        rig.price("106")
        rig.judge()
        rig.cycle.run()
        assertTrue(rig.orders().isEmpty())
        val sat = Rig(start = Instant.parse("2026-11-21T01:00:00Z")) // 토요일
        sat.price("106")
        sat.judge()
        sat.cycle.run()
        assertTrue(sat.orders().isEmpty())
    }

    @Test
    fun cycleRecordsEngineStatusInPaperMode() {
        val rig = Rig()
        rig.cycle.run()
        val s = assertNotNull(rig.store.status.find())
        assertEquals(com.traid.trading.command.domain.TradingMode.PAPER, s.mode)
        assertEquals(rig.clock.now, s.lastCycleAt)
    }

    @Test
    fun everyOrderCarriesRuleSnapshotLimitsAndMode() {
        val rig = Rig()
        rig.enter()
        rig.price("118")
        rig.cycle.run()
        rig.orders().forEach {
            assertEquals(com.traid.trading.command.domain.TradingMode.PAPER, it.mode)
            assertTrue(it.ruleId.isNotBlank())
            assertTrue(it.inputSnapshot.values.isNotEmpty())
            assertEquals(rig.limits.maxOrdersPerDay, it.limitsState.maxOrdersPerDay)
        }
        assertTrue(RuleSet("v", "jev").exit.stopLossPct.signum() < 0)
    }
}
