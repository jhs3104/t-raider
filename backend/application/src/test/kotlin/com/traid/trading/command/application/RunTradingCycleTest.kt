package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.service.RuleEvaluatorService
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.MarketTrendGate
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import org.junit.jupiter.api.Test
import java.math.BigDecimal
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
        val position = assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(2830, position.quantity)
        val stop = rig.orders().single { it.kind == OrderKind.PROTECTIVE }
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
        assertEquals(1, rig.orders().count { it.kind == OrderKind.PROTECTIVE })
    }

    @Test
    fun sameJudgmentDoesNotBuyTwice() {
        val rig = Rig()
        rig.enter()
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
        rig.price("100.5")
        rig.cycle.run()
        assertEquals(RuleEvaluatorService.STOP_LOSS, rig.orders().single { it.kind == OrderKind.EXIT }.ruleId)
        rig.price("99.5")
        rig.cycle.run()
        assertNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertTrue(rig.live().isEmpty(), "no live orders left: ${rig.live()}")
        assertEquals(
            1,
            rig
                .orders()
                .mapNotNull { it.fill }
                .count { it.side == Side.SELL },
        )
        val exit = rig.orders().single { it.kind == OrderKind.EXIT }
        assertEquals(OrderStatus.CANCELLED, exit.status)
        assertEquals(
            RuleEvaluatorService.PROTECTIVE,
            rig.store.trades
                .findAll(PaperBook.RULES)
                .single()
                .exitRuleId,
        )
    }

    @Test
    fun exitFillCancelsProtectiveStop() {
        val rig = Rig()
        rig.enter()
        rig.price("118")
        rig.cycle.run()
        rig.cycle.run()
        assertNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        val stop = rig.orders().single { it.kind == OrderKind.PROTECTIVE }
        assertEquals(OrderStatus.CANCELLED, stop.status)
        assertEquals(
            BrokerOrderStatus.CANCELLED,
            rig.paper
                .find(stop.id)
                .state()
                ?.status,
        )
        assertTrue(rig.live().isEmpty())
        assertEquals(
            "exit.take_profit",
            rig.store.trades
                .findAll(PaperBook.RULES)
                .single()
                .exitRuleId,
        )
        assertTrue(
            rig.store.trades
                .findAll(PaperBook.RULES)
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
        val other = com.traid.common.Symbol("000660")
        rig.watch += com.traid.common.Instrument(other, Market.KR, "SK하이닉스")
        rig.quotes.closes[other] = rig.quotes.closes.getValue(SAMSUNG)
        rig.price("20000", other)
        rig.judge("j2", symbol = other)
        rig.cycle.run()
        val pending = rig.orders().single { it.symbol == other }
        assertEquals(OrderStatus.SUBMITTED, pending.status)
        rig.price("30000", other)
        rig.broker.submits.clear()

        rig.killed = true
        rig.price("101")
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
        assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertTrue(rig.orders().none { it.kind == OrderKind.EXIT })
        val stop = rig.orders().single { it.kind == OrderKind.PROTECTIVE }
        assertEquals(OrderStatus.CANCELLED, stop.status)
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
        rig.price("100.5")
        rig.judge("fresh-but-old", at = rig.clock.now.minus(Duration.ofHours(2)), symbol = SAMSUNG)
        rig.cycle.run()
        val exit = rig.orders().single { it.kind == OrderKind.EXIT }
        assertEquals(RuleEvaluatorService.STOP_LOSS, exit.ruleId)
        assertEquals(1, rig.orders().count { it.kind == OrderKind.ENTRY })
    }

    @Test
    fun futureJudgmentLeakedByTheSourceIsIgnored() {
        val leaky = LeakyJudgments()
        val rig = Rig(judgmentSource = leaky)
        rig.price("106")
        leaky.all +=
            JudgmentInput(
                "future",
                SAMSUNG,
                Market.KR,
                JudgmentDirection.POSITIVE,
                bd("0.95"),
                "jev",
                rig.clock.now.plusSeconds(60),
                false,
                false,
                false,
                true,
            )
        rig.cycle.run()
        assertTrue(rig.orders().isEmpty())
    }

    @Test
    fun oldAndNonActionableJudgmentsLeakedByTheSourceAreIgnored() {
        val leaky = LeakyJudgments()
        val rig = Rig(judgmentSource = leaky)
        rig.price("106")
        val base =
            JudgmentInput(
                "x",
                SAMSUNG,
                Market.KR,
                JudgmentDirection.POSITIVE,
                bd("0.95"),
                "jev",
                rig.clock.now.minusSeconds(60),
                false,
                false,
                false,
                true,
            )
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
        rig.store.ledgers.save(
            DailyLedger(PaperBook.RULES, DailyLedger.dateOf(rig.clock.instant()), realizedPnlKrw = bd("-30000"), ordersSubmitted = 2),
        )
        rig.price("100.5")
        rig.judge("j9", symbol = SAMSUNG)
        val report = rig.cycle.run()
        assertEquals(1, report.intents.count { it.ruleId == RuleEvaluatorService.STOP_LOSS && it.outcome == "SENT" })
    }

    @Test
    fun refusedEntryIsRecordedWithReason() {
        val rig =
            Rig(
                limits =
                    com.traid.trading.command.domain.vo
                        .TradingLimits(maxOrdersPerDay = 1),
            )
        rig.price("106")
        rig.store.ledgers.save(DailyLedger(PaperBook.RULES, DailyLedger.dateOf(rig.clock.instant()), ordersSubmitted = 1))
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
        val report = rig.cycle.run()
        assertEquals(1, rig.broker.submits.count { it.kind == OrderKind.ENTRY })
        assertEquals(
            OrderStatus.FILLED,
            rig.store.orders
                .find(order.id)
                ?.status,
        )
        assertTrue(report.fillsApplied + report.reconciled.size >= 1)
        assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
    }

    @Test
    fun unknownOrderTheBrokerNeverSawIsResolvedAsNeverArrived() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        rig.broker.mode = SpyMode.TIMEOUT_LOST
        rig.cycle.run()
        val id = rig.orders().single().id
        rig.broker.mode = SpyMode.NORMAL
        val report = rig.cycle.run()
        assertTrue(report.unresolved.isEmpty())
        val order = rig.store.orders.find(id)!!
        assertEquals(OrderStatus.CANCELLED, order.status)
        assertTrue(order.reason!!.contains("never arrived"))
    }

    @Test
    fun unknownOrderStaysUnknownWhenTheLookupFailsAndRaisesAnAlert() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        rig.broker.mode = SpyMode.TIMEOUT_LOST
        rig.cycle.run()
        val id = rig.orders().single().id
        rig.broker.mode = SpyMode.NORMAL
        rig.broker.findFails = true
        rig.judge("j2")
        val report = rig.cycle.run()
        assertEquals(listOf(id), report.unresolved)
        assertEquals(
            OrderStatus.UNKNOWN,
            rig.store.orders
                .find(id)
                ?.status,
        )
        assertTrue(report.alerts.any { it.contains("UNKNOWN") && it.contains(id.value) })
        assertEquals(1, rig.broker.submits.size)
    }

    @Test
    fun staleEntryOrderIsCancelled() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        rig.cycle.run()
        rig.price("107")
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
        rig.paper.cancel(entry.id)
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
        assertEquals(com.traid.trading.command.domain.vo.TradingMode.PAPER, s.mode)
        assertEquals(rig.clock.now, s.lastCycleAt)
    }

    @Test
    fun everyOrderCarriesRuleSnapshotLimitsAndMode() {
        val rig = Rig()
        rig.enter()
        rig.price("118")
        rig.cycle.run()
        rig.orders().forEach {
            assertEquals(com.traid.trading.command.domain.vo.TradingMode.PAPER, it.mode)
            assertTrue(it.ruleId.isNotBlank())
            assertTrue(it.inputSnapshot.values.isNotEmpty())
            assertEquals(rig.limits.maxOrdersPerDay, it.limitsState.maxOrdersPerDay)
        }
        assertTrue(RuleSet("v", "jev").exit.stopLossPct.signum() < 0)
    }

    @Test
    fun pauseEntriesCancelsEntriesButKeepsProtectionAndExits() {
        val rig = Rig()
        rig.enter()
        rig.killed = true
        rig.pauseOnly = true
        rig.price("100.5")
        rig.judge("j9", at = rig.clock.now.minusSeconds(10))
        val report = rig.cycle.run()
        assertEquals(KillLevel.PAUSE_ENTRIES, report.killLevel)
        assertEquals(OrderStatus.SUBMITTED, rig.orders().single { it.kind == OrderKind.PROTECTIVE }.status)
        assertEquals(1, rig.orders().count { it.kind == OrderKind.EXIT })
        assertEquals(1, rig.orders().count { it.kind == OrderKind.ENTRY })
    }

    @Test
    fun haltDoesNotLetTheSimulatedProtectiveOrderFireAndResumeReplacesIt() {
        val rig = Rig()
        rig.enter()
        rig.killed = true
        rig.price("90")
        rig.cycle.run()
        assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(OrderStatus.CANCELLED, rig.orders().single { it.kind == OrderKind.PROTECTIVE }.status)
        rig.killed = false
        rig.cycle.run()
        assertEquals(2, rig.orders().count { it.kind == OrderKind.PROTECTIVE })
    }

    @Test
    fun aFailingStepDoesNotStopExitsOrProtection() {
        val rig = Rig()
        rig.enter()
        rig.price("100.5")
        val failing =
            RunTradingCycle(
                rig.rules,
                rig.broker,
                rig.gateway,
                rig.fills,
                { KillSwitchState(false) },
                rig.quotes,
                object : JudgmentSource {
                    override fun judgments(
                        notBefore: java.time.Instant,
                        asOf: java.time.Instant,
                    ): List<com.traid.trading.command.domain.vo.JudgmentInput> = error("db down")

                    override fun nasdaqChangePct(asOf: java.time.Instant) = error("db down")
                },
                { error("watchlist down") },
                rig.calendar,
                rig.store.orders,
                rig.store.positions,
                rig.portfolios,
                rig.store.status,
                rig.clock,
                EntryGate.OPEN,
                rig.fxSettler,
            )
        val report = failing.run()
        assertTrue(report.failures.isNotEmpty())
        assertEquals(1, rig.orders().count { it.kind == OrderKind.EXIT })
    }

    @Test
    fun aFailingIndexSourceClosesTheTrendGateButExitsStillGo() {
        var down = false
        val rising =
            IndexCloseSource { _, before, count ->
                if (down) error("index down")
                (1..count).map { DailyClose(before.minusDays((count - it + 1).toLong()), BigDecimal(1_000 + it)) }
            }
        val rig = Rig(rules = Rig().rules.copy(marketTrendGate = MarketTrendGate(enabled = true)), indexCloses = rising)
        rig.enter()
        assertEquals(1, rig.orders().count { it.kind == OrderKind.ENTRY }, "the gate is open while the index rises")
        down = true
        rig.price("100.5")
        val report = rig.cycle.run()
        assertTrue(report.failures.any { it.startsWith("indexCloses") || it.startsWith("marketTrend") }, "got ${report.failures}")
        assertEquals(RuleEvaluatorService.STOP_LOSS, rig.orders().single { it.kind == OrderKind.EXIT }.ruleId)
    }

    @Test
    fun haltCancelsBeforePollingFillsSoAnEntryCannotFillAfterTheStop() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        rig.cycle.run()
        rig.killed = true
        rig.cycle.run()
        assertTrue(rig.orders().single().status == OrderStatus.CANCELLED)
        assertNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
    }

    @Test
    fun repeatedlyRejectedExitIsBackedOffAndAlerted() {
        val rig = Rig()
        rig.enter()
        rig.price("100.5")
        rig.broker.mode = SpyMode.REJECT
        repeat(5) { rig.cycle.run() }
        assertTrue(rig.orders().count { it.kind == OrderKind.EXIT } <= 3)
        assertTrue(
            rig.store.status
                .find()!!
                .alerts
                .any { it.contains("not retried") },
        )
    }

    @Test
    fun aProtectiveSellDoesNotDependOnTheExchangeRate() {
        val rig = Rig()
        val aapl = com.traid.common.Symbol("AAPL")
        val entry =
            rig
                .intent(
                    Side.BUY,
                    OrderKind.ENTRY,
                    qty = 1,
                    limit = "100",
                    last = "100",
                    symbol = aapl,
                ).copy(market = com.traid.common.Market.US)
        assertTrue(rig.gateway.submit(entry) is SubmitOutcome.Sent)
        rig.paper.pollFills().forEach { rig.fills.apply(it) }
        assertNotNull(rig.store.positions.find(PaperBook.RULES, aapl))
        rig.quotes.fxFails = true
        rig.cycle.run()
        val protective = rig.orders().single { it.kind == OrderKind.PROTECTIVE && it.symbol == aapl }
        assertEquals(OrderStatus.SUBMITTED, protective.status)
        assertTrue(protective.limitsState.quoteStale)
        assertTrue(protective.limitsState.fxMissing)
        assertEquals(null, protective.limitsState.symbolExposureKrw)
    }
}
