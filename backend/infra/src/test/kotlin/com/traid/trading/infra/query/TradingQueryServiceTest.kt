package com.traid.trading.infra.query

import com.traid.common.Market
import com.traid.trading.command.application.BacktestRecord
import com.traid.trading.command.application.BacktestResult
import com.traid.trading.command.application.BacktestResultStore
import com.traid.trading.command.application.EngineStatus
import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.application.MembershipStatus
import com.traid.trading.command.application.Rig
import com.traid.trading.command.application.RuleStat
import com.traid.trading.command.application.SelectionStatus
import com.traid.trading.command.application.bd
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.TradingMode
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

    private class MemKillStore(
        var state: KillSwitchState? = null,
    ) : KillSwitchStore {
        override fun read() = state

        override fun write(
            state: KillSwitchState,
            by: String,
            at: Instant,
        ) {
            this.state = state.copy(since = at)
        }

        override fun writeIfUnchanged(
            expected: KillSwitchState?,
            state: KillSwitchState,
            by: String,
            at: Instant,
        ): Boolean = false
    }

    private fun service(
        rig: Rig,
        backtests: BacktestResultStore = MemBacktests(),
        killStore: KillSwitchStore = MemKillStore(),
    ) = TradingQueryService(
        rig.store.positions,
        rig.store.orders,
        rig.store.ledgers,
        rig.limits,
        rig.quotes,
        {
            com.traid.trading.command.domain.entity
                .KillSwitchState(rig.killed, if (rig.killed) "drill" else null)
        },
        killStore,
        rig.store.pendingFx,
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
    fun anOldPositionIsShownAsFixedAndALevelPositionShowsItsStopTargetAndTrailState() {
        val rig = Rig()
        rig.enter("106")
        val old = service(rig).positions().single()
        assertEquals("FIXED", old.exitPolicy)
        assertNull(old.stopPrice)
        assertEquals(false, old.trailing)

        val held = rig.store.positions.find(com.traid.trading.command.application.SAMSUNG)!!
        rig.store.positions.save(
            held.copy(
                exitPolicy = com.traid.trading.command.domain.vo.ExitPolicy.LEVEL,
                stopPrice = bd("104"),
                targetPrice = bd("120"),
                highestClose = bd("112"),
                trailing = true,
                maxHoldingTradingDays = 10,
            ),
        )
        val level = service(rig).positions().single()
        assertEquals("LEVEL", level.exitPolicy)
        assertEquals(0, bd("104").compareTo(level.stopPrice))
        assertEquals(0, bd("120").compareTo(level.targetPrice))
        assertEquals(0, bd("112").compareTo(level.highestClose))
        assertEquals(true, level.trailing)
        assertEquals(10, level.maxHoldingTradingDays)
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
    fun theStatusCarriesTheSelectionAndExplainsWhichMarketHasNoEntries() {
        val rig = Rig()
        val none = KillSwitchState(KillLevel.NONE, null, rig.clock.now)
        val sel =
            SelectionStatus(
                "INDEX_MEMBERS",
                rig.clock.now,
                listOf(
                    MembershipStatus(Market.KR, true, null, rig.clock.now.minusSeconds(86400), 200),
                    MembershipStatus(
                        Market.US,
                        false,
                        "index members of US are older than 14 days (refreshed x)",
                        rig.clock.now.minusSeconds(
                            86400L * 20,
                        ),
                        500,
                    ),
                ),
                listOf("005930"),
                10,
                4,
                2,
                1,
                3,
                mapOf("not_index_member" to 2, "membership_missing_or_stale" to 1),
            )
        rig.store.status.save(EngineStatus(TradingMode.PAPER, none, rig.clock.now, "s", heartbeatAt = rig.clock.now, selection = sel))
        val s = service(rig).status()
        val view = assertNotNull(s.selection)
        assertEquals("INDEX_MEMBERS", view.scope)
        assertEquals(listOf("005930"), view.candidates)
        assertEquals(4, view.qualified)
        assertEquals(2, view.passedMembership)
        assertEquals(1, view.entered)
        assertEquals(3, view.rejected)
        assertEquals(mapOf("not_index_member" to 2, "membership_missing_or_stale" to 1), view.rejections)
        assertEquals(listOf(true, false), view.markets.map { it.usable })
        // 낡은 시장은 신규 진입이 없다는 이유가 상태에 붙는다. 사용할 수 있는 시장은 붙지 않는다.
        assertTrue(s.entriesDisabledReason!!.contains("US"))
        assertTrue(!s.entriesDisabledReason!!.contains("KR"))
    }

    @Test
    fun withoutACycleThereIsNoSelectionAndNoReason() {
        val s = service(Rig()).status()
        assertNull(s.selection)
        assertNull(s.entriesDisabledReason)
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
        rig.store.status.save(
            EngineStatus(TradingMode.PAPER, halt, rig.clock.now.minusSeconds(3600), "s", heartbeatAt = rig.clock.now.minusSeconds(3600)),
        )
        assertEquals("NONE", service(rig).status().killLevel)
    }

    @Test
    fun resumeAfterAHaltRowIsNotRevivedByTheEnginesOlderStatusRow() {
        val rig = Rig()
        val store = MemKillStore()
        // 엔진이 HALT를 보고했고(순환 10초 전) 사용자가 5초 전에 RESUME했다. 엔진은 아직 다음 순환을 쓰지 않았다.
        val halt = KillSwitchState(KillLevel.HALT, "stop", rig.clock.now, "db")
        rig.store.status.save(EngineStatus(TradingMode.PAPER, halt, rig.clock.now.minusSeconds(10), "s", heartbeatAt = rig.clock.now))
        store.write(KillSwitchState(), "app", rig.clock.now.minusSeconds(5))
        val s = service(rig, killStore = store).status()
        assertEquals("NONE", s.killLevel)
        assertEquals("NONE", s.requestedKillLevel)
        assertEquals(false, s.killSwitchStopped)
        // 엔진이 RESUME 뒤에 또 HALT를 보고하면(메모리 정지 등) 그때는 센 쪽을 따른다.
        rig.store.status.save(EngineStatus(TradingMode.PAPER, halt, rig.clock.now.minusSeconds(1), "s", heartbeatAt = rig.clock.now))
        assertEquals("HALT", service(rig, killStore = store).status().killLevel)
        assertEquals("NONE", service(rig, killStore = store).status().requestedKillLevel)
    }

    @Test
    fun heartbeatsAloneDoNotKeepAnOldHaltAliveWhenTheStatusSavesFail() {
        val rig = Rig()
        // 순환이 상태를 쓰지 못한다(마지막 순환 기록이 오래됨). 심장박동만 계속 온다.
        val halt = KillSwitchState(KillLevel.HALT, "old", rig.clock.now.minusSeconds(600), "db")
        rig.store.status.save(
            EngineStatus(TradingMode.PAPER, halt, rig.clock.now.minusSeconds(600), "s", heartbeatAt = rig.clock.now.minusSeconds(2)),
        )
        val s = service(rig).status()
        assertEquals(true, s.engineAlive)
        assertEquals("NONE", s.killLevel)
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
        assertEquals(false, v.chartFilter)
        assertTrue("chart filter" !in v.note.lowercase())
        // 차트 거름망을 켠 실행은 그 사실이 조회 모델과 설명에 남는다(ADR-0024).
        store.save(BacktestRecord(Instant.EPOCH, "v1", null, null, result, entryPaths = listOf("entry.judgment_sma"), chartFilter = true))
        val filtered = assertNotNull(service(rig, store).latestBacktest())
        assertEquals(true, filtered.chartFilter)
        assertTrue("Chart filter: on" in filtered.note, "got ${filtered.note}")
    }
}
