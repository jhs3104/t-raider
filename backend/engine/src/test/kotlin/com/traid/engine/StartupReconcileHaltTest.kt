package com.traid.engine

import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.vo.KillLevel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import java.nio.file.Path
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StartupReconcileHaltTest {
    @TempDir lateinit var dir: Path
    private lateinit var ctx: ConfigurableApplicationContext
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun boot() {
        ctx =
            SpringApplicationBuilder(EngineApplication::class.java)
                .profiles("fake")
                .run(
                    "--traid.trading.autostart=false",
                    "--traid.trading.stop-file=${dir.resolve("STOP")}",
                    "--traid.toss.client-id=",
                    "--traid.toss.client-secret=",
                )
        jdbc = ctx.getBean(JdbcTemplate::class.java)
        listOf("trading_order", "trading_position", "trading_paper_order", "trading_paper_position", "trading_paper_meta")
            .forEach { jdbc.update("delete from $it") }
        jdbc.update("update trading_kill_switch set level = 'NONE', reason = null where id = 1")
    }

    @AfterEach
    fun close() {
        jdbc.update("delete from trading_position")
        jdbc.update("update trading_kill_switch set level = 'NONE', reason = null where id = 1")
        ctx.close()
    }

    @Test
    fun aCleanStartDoesNotHalt() {
        assertTrue(ctx.getBean(EngineRunner::class.java).startup().clean)
        assertEquals("NONE", jdbc.queryForObject("select level from trading_kill_switch where id = 1", String::class.java))
    }

    @Test
    fun mismatchesAtStartupRaiseAnAlertAndStartInHaltUntilTheUserResumes() {
        // 저장소에는 보유 종목이 있는데 모의 증권사는 모른다.
        jdbc.update(
            """insert into trading_position (symbol, market, quantity, avg_cost, entry_fee, opened_at, entry_rule_id, entry_order_id, initial_quantity, realized_native)
               values ('005930', 'KR', 10, 100, 0, current_timestamp, 'entry.judgment_sma', 'o-1', 10, 0)""",
        )
        val report = ctx.getBean(EngineRunner::class.java).startup()
        assertTrue(!report.clean)
        val row = jdbc.queryForMap("select level, reason, changed_by from trading_kill_switch where id = 1")
        assertEquals("HALT", row["level"])
        assertEquals("engine", row["changed_by"])
        assertTrue(row["reason"].toString().contains("RESUME with confirm"))
        // 엔진이 읽는 비상 정지도 HALT이고 DB 경로다.
        val state = ctx.getBean(com.traid.trading.command.application.KillSwitch::class.java).state()
        assertEquals(KillLevel.HALT, state.level)
        assertEquals("db", state.source)
        val status = ctx.getBean(com.traid.trading.infra.persistence.JdbcEngineStatusStore::class.java).find()
        assertNotNull(status)
        assertTrue(status.alerts.any { it.contains("startup reconcile mismatch") })
        // 사용자가 확인하고 해제(RESUME)하면 풀린다.
        ctx.getBean(KillSwitchStore::class.java).write(KillSwitchState(KillLevel.NONE), "app", Instant.now())
        assertEquals(KillLevel.NONE, ctx.getBean(com.traid.trading.command.application.KillSwitch::class.java).state().level)
    }

    private class FlakyKillStore(
        private val delegate: KillSwitchStore,
        var failing: Boolean = true,
    ) : KillSwitchStore by delegate {
        override fun write(
            state: KillSwitchState,
            by: String,
            at: Instant,
        ) {
            check(!failing) { "database write failed" }
            delegate.write(state, by, at)
        }

        override fun writeIfUnchanged(
            expected: KillSwitchState?,
            state: KillSwitchState,
            by: String,
            at: Instant,
        ): Boolean {
            check(!failing) { "database write failed" }
            return delegate.writeIfUnchanged(expected, state, by, at)
        }
    }

    private fun startupWith(
        store: KillSwitchStore,
        stopFile: com.traid.trading.infra.adapter.StopFile,
        pending: com.traid.trading.infra.adapter.PendingKillState,
    ) = com.traid.trading.command.application.EngineStartup(
        ctx.getBean(com.traid.trading.command.application.ReconcileOnStartup::class.java),
        store,
        com.traid.trading.infra.adapter.CompositeKillSwitch(
            ctx.getBean(KillSwitchStore::class.java),
            stopFile,
            java.time.Clock.systemUTC(),
            pending,
        ),
        { stopFile.create() },
        pending,
        ctx.getBean(com.traid.trading.infra.persistence.JdbcEngineStatusStore::class.java),
        ctx.getBean(com.traid.trading.infra.persistence.JdbcEngineStatusStore::class.java),
        ctx.getBean(com.traid.trading.infra.persistence.ViewJudgmentSource::class.java),
        ctx.getBean(com.traid.trading.infra.file.LoadedRules::class.java).rules,
        "v1",
        "h",
        ctx.getBean(com.traid.trading.command.application.EngineInputsProbe::class.java),
        com.traid.trading.command.domain.vo.TradingMode.PAPER,
        java.time.Clock.systemUTC(),
    )

    private fun position() =
        jdbc.update(
            """insert into trading_position (symbol, market, quantity, avg_cost, entry_fee, opened_at, entry_rule_id, entry_order_id, initial_quantity, realized_native)
               values ('005930', 'KR', 10, 100, 0, current_timestamp, 'entry.judgment_sma', 'o-1', 10, 0)""",
        )

    @Test
    fun ifTheDatabaseWriteFailsTheStopFileKeepsTheHaltAcrossARestartBeforeAnyCycleRuns() {
        position()
        val stop =
            com.traid.trading.infra.adapter
                .StopFile(dir.resolve("STOP"))
        val flaky = FlakyKillStore(ctx.getBean(KillSwitchStore::class.java))
        startupWith(
            flaky,
            stop,
            com.traid.trading.infra.adapter
                .PendingKillState(),
        ).start()
        // DB에는 쓰지 못했지만 정지 파일이 만들어졌다.
        assertEquals("NONE", jdbc.queryForObject("select level from trading_kill_switch where id = 1", String::class.java))
        assertTrue(
            java.nio.file.Files
                .exists(dir.resolve("STOP")),
        )
        // 재시작해서 대사가 깨끗해진 것처럼 보여도(메모리 정지는 사라졌다) 정지 파일 때문에 전체 정지다.
        jdbc.update("delete from trading_position")
        val after =
            com.traid.trading.infra.adapter
                .CompositeKillSwitch(ctx.getBean(KillSwitchStore::class.java), stop, java.time.Clock.systemUTC())
                .state()
        assertEquals(KillLevel.HALT, after.level)
        assertTrue(after.source!!.contains("file"))
        assertTrue(status(ctx).entriesDisabledReason!!.contains("stop file"))
    }

    @Test
    fun ifNeitherTheDatabaseNorTheStopFileCanBeWrittenTheEngineFailsToStartWithoutScheduling() {
        position()
        // 정지 파일의 부모가 일반 파일이라 만들 수 없다.
        val blocker =
            java.nio.file.Files
                .createFile(dir.resolve("blocker"))
        val stop =
            com.traid.trading.infra.adapter
                .StopFile(blocker.resolve("STOP"))
        val flaky = FlakyKillStore(ctx.getBean(KillSwitchStore::class.java))
        val startup =
            startupWith(
                flaky,
                stop,
                com.traid.trading.infra.adapter
                    .PendingKillState(),
            )
        kotlin.test.assertFailsWith<com.traid.trading.command.application.StartupAbortedException> { startup.start() }
        val cycleBefore = ctx.getBean(com.traid.trading.infra.persistence.JdbcEngineStatusStore::class.java).find()?.lastCycleAt
        val runner =
            EngineRunner(
                ctx.getBean(com.traid.trading.command.application.RunTradingCycle::class.java),
                startup,
                ctx.getBean(com.traid.trading.infra.file.LoadedRules::class.java),
                com.traid.trading.command.domain.vo.TradingMode.PAPER,
                java.time.Duration.ofMillis(20),
                autostart = true,
            )
        kotlin.test.assertFailsWith<com.traid.trading.command.application.StartupAbortedException> {
            runner.run(org.springframework.boot.DefaultApplicationArguments())
        }
        Thread.sleep(150)
        // 순환이 예약되지 않았으므로 순환 기록이 없다.
        assertEquals(cycleBefore, ctx.getBean(com.traid.trading.infra.persistence.JdbcEngineStatusStore::class.java).find()?.lastCycleAt)
        runner.destroy()
    }

    private fun status(c: ConfigurableApplicationContext) =
        c.getBean(com.traid.trading.infra.persistence.JdbcEngineStatusStore::class.java).find()!!

    @Test
    fun aRaisedAppThresholdNeverStopsTheEngineStartingItOnlyDisablesEntriesAndSaysWhy() {
        jdbc.update("delete from judgment_threshold")
        jdbc.update("insert into judgment_threshold (model_id, threshold, updated_at) values ('jev', 0.9, current_timestamp)")
        try {
            val startup = ctx.getBean(com.traid.trading.command.application.EngineStartup::class.java)
            ctx.getBean(EngineRunner::class.java).startup() // 기본 규칙의 0.8 < 0.9여도 예외가 없다
            assertTrue(startup.blockedReason()!!.contains("withhold threshold"))
            assertTrue(status(ctx).entriesDisabledReason!!.contains("withhold threshold"))
            // 순환(청산과 보호 주문)은 계속 돈다.
            ctx.getBean(EngineRunner::class.java).tick()
            assertNotNull(status(ctx).lastCycleAt)
            assertTrue(status(ctx).alerts.any { it.contains("withhold threshold") })
        } finally {
            jdbc.update("delete from judgment_threshold")
        }
        ctx.getBean(EngineRunner::class.java).tick()
        assertTrue(status(ctx).alerts.none { it.contains("withhold threshold") }) // 기준값이 없어지면(알 수 없음) 진입은 다시 열린다
    }
}
