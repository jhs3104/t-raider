package com.traid.trading.infra

import com.traid.trading.command.application.BacktestRecord
import com.traid.trading.command.application.BacktestResult
import com.traid.trading.command.application.BacktestResultStore
import com.traid.trading.command.application.EngineStatus
import com.traid.trading.command.application.Rig
import com.traid.trading.command.application.RuleStat
import com.traid.trading.command.application.bd
import com.traid.trading.command.domain.KillLevel
import com.traid.trading.command.domain.KillSwitchState
import com.traid.trading.command.domain.OrderKind
import com.traid.trading.command.domain.TradingMode
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TradingQueryServiceTest {
    private class MemBacktests(
        var record: BacktestRecord? = null,
    ) : BacktestResultStore {
        override fun save(record: BacktestRecord) {
            this.record = record
        }

        override fun latest() = record
    }

    private fun service(
        rig: Rig,
        backtests: BacktestResultStore = MemBacktests(),
    ) = TradingQueryService(
        rig.store.positions,
        rig.store.orders,
        rig.store.ledgers,
        rig.limits,
        rig.quotes,
        {
            com.traid.trading.command.domain
                .KillSwitchState(rig.killed, if (rig.killed) "drill" else null)
        },
        rig.store.status,
        backtests,
        rig.store.trades,
        rig.portfolios,
        rig.clock,
    )

    @Test
    fun positionsShowReturnAndProtectiveStop() {
        val rig = Rig()
        rig.enter("106")
        rig.price("111.3")
        val p = service(rig).positions().single()
        assertEquals("005930", p.symbol)
        assertEquals(2830, p.quantity)
        assertEquals(0, bd("5.00").compareTo(p.returnPct))
        assertEquals(0, bd("100").compareTo(p.protectiveOrderPrice))
    }

    @Test
    fun ordersShowReasonsSnapshotAndLimitState() {
        val rig = Rig()
        rig.enter()
        val orders = service(rig).orders(10)
        assertEquals(2, orders.size)
        val entry = orders.single { it.kind == OrderKind.ENTRY.name }
        assertEquals("entry.judgment_sma", entry.ruleId)
        assertEquals("PAPER", entry.mode)
        assertEquals(listOf("j1"), entry.judgmentIds)
        assertEquals("0.9", entry.inputValues["probability"])
        assertEquals(10, entry.limits.maxOrdersPerDay)
        assertEquals(true, entry.optimisticFill)
        assertNotNull(entry.fillPrice)
        assertEquals(1, service(rig).orders(1).size)
    }

    @Test
    fun limitsTodayShowUsage() {
        val rig = Rig()
        rig.enter()
        val l = service(rig).limitsToday()
        assertEquals(2, l.ordersToday)
        assertEquals(1, l.holdings)
        assertEquals(false, l.buysHalted)
        assertEquals(0, bd("30000").compareTo(l.dailyLossKrw))
    }

    @Test
    fun engineStatusShowsModeKillSwitchAndLastCycle() {
        val rig = Rig()
        assertNull(service(rig).status().lastCycleAt)
        rig.killed = true
        rig.cycle.run()
        val s = service(rig).status()
        assertEquals("PAPER", s.mode)
        assertTrue(s.killSwitchStopped)
        assertEquals("drill", s.killSwitchReason)
        assertEquals("HALT", s.killLevel)
        assertEquals(rig.clock.now, s.lastCycleAt)
    }

    @Test
    fun theScreenShowsTheStrongerLevelTheEngineReportsAndItsSource() {
        val rig = Rig()
        val halt = KillSwitchState(KillLevel.HALT, "startup mismatch", rig.clock.now, "memory")
        rig.store.status.save(EngineStatus(TradingMode.PAPER, halt, rig.clock.now, "s", heartbeatAt = rig.clock.now))
        // 이 쪽(app)이 읽은 DB와 정지 파일은 NONE이지만 살아 있는 엔진이 전체 정지라고 말한다.
        val s = service(rig).status()
        assertEquals("HALT", s.killLevel)
        assertTrue(s.killSwitchStopped)
        assertTrue(s.killSwitchSource!!.contains("engine"))
        assertTrue(s.killSwitchSource!!.contains("memory"))
        assertEquals("startup mismatch", s.killSwitchReason)
    }

    @Test
    fun aDeadEnginesOldReportDoesNotOverrideTheKillSwitchTheAppReads() {
        val rig = Rig()
        val halt = KillSwitchState(KillLevel.HALT, "old", rig.clock.now, "memory")
        rig.store.status.save(EngineStatus(TradingMode.PAPER, halt, rig.clock.now, "s", heartbeatAt = rig.clock.now.minusSeconds(3600)))
        assertEquals("NONE", service(rig).status().killLevel)
    }

    @Test
    fun backtestSummaryIsMappedFromStoredRecord() {
        val rig = Rig()
        val store = MemBacktests()
        assertNull(service(rig, store).latestBacktest())
        val result =
            BacktestResult(
                trades = emptyList(),
                netPnlKrw = bd("100"),
                maxDrawdownKrw = bd("20"),
                winRate = bd("0.5"),
                tradeCount = 2,
                byEntryRule = listOf(RuleStat("entry.judgment_sma", 2, 1, bd("100"))),
                byExitRule = emptyList(),
                refusals = emptyMap(),
                ordersSubmitted = 4,
                openPositions = emptyList(),
                equityCurve = emptyList(),
            )
        store.save(BacktestRecord(Instant.EPOCH, "v1", null, null, result))
        val v = assertNotNull(service(rig, store).latestBacktest())
        assertEquals(2, v.tradeCount)
        assertEquals("v1", v.ruleSetVersion)
        assertEquals("entry.judgment_sma", v.byEntryRule.single().ruleId)
        assertTrue(v.optimistic)
    }
}
