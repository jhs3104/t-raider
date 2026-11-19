package com.traid.engine

import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.domain.KillLevel
import com.traid.trading.command.domain.KillSwitchState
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
    }

    @Test
    fun ifTheStartupHaltCannotBeWrittenTheEngineStaysHaltedInMemoryAndRetriesEveryCycle() {
        jdbc.update(
            """insert into trading_position (symbol, market, quantity, avg_cost, entry_fee, opened_at, entry_rule_id, entry_order_id, initial_quantity, realized_native)
               values ('005930', 'KR', 10, 100, 0, current_timestamp, 'entry.judgment_sma', 'o-1', 10, 0)""",
        )
        val real = ctx.getBean(KillSwitchStore::class.java)
        val flaky = FlakyKillStore(real)
        val pending =
            com.traid.trading.infra
                .PendingKillState()
        val clock = java.time.Clock.systemUTC()
        val composite =
            com.traid.trading.infra.CompositeKillSwitch(
                real,
                com.traid.trading.infra
                    .StopFile(dir.resolve("STOP")),
                clock,
                pending,
            )
        val runner =
            EngineRunner(
                ctx.getBean(com.traid.trading.command.application.RunTradingCycle::class.java),
                ctx.getBean(com.traid.trading.command.application.ReconcileOnStartup::class.java),
                ctx.getBean(com.traid.trading.infra.persistence.JdbcEngineStatusStore::class.java),
                flaky,
                pending,
                ctx.getBean(com.traid.trading.infra.TossQuoteSource::class.java),
                ctx.getBean(com.traid.trading.infra.views.ViewJudgmentSource::class.java),
                ctx.getBean(com.traid.trading.infra.rules.LoadedRules::class.java),
                com.traid.trading.command.domain.TradingMode.PAPER,
                clock,
                java.time.Duration.ofSeconds(10),
                autostart = false,
            )
        runner.startup()
        // DB에는 쓰지 못했지만 정지는 메모리에서 지켜진다.
        assertEquals("NONE", jdbc.queryForObject("select level from trading_kill_switch where id = 1", String::class.java))
        composite.state().let {
            assertEquals(KillLevel.HALT, it.level)
            assertTrue(it.source!!.contains("memory"))
        }
        assertTrue(status(ctx).entriesDisabledReason!!.contains("kept in memory"))
        // DB가 돌아오면 다음 순환에서 다시 쓰고 메모리 정지를 푼다.
        flaky.failing = false
        runner.tick()
        assertEquals("HALT", jdbc.queryForObject("select level from trading_kill_switch where id = 1", String::class.java))
        assertEquals(null, pending.state)
        assertEquals("db", composite.state().source)
    }

    private fun status(c: ConfigurableApplicationContext) =
        c.getBean(com.traid.trading.infra.persistence.JdbcEngineStatusStore::class.java).find()!!

    @Test
    fun theEngineRefusesToStartWhenTheEntryProbabilityIsBelowTheRecordedThreshold() {
        jdbc.update("delete from judgment_threshold")
        jdbc.update("insert into judgment_threshold (model_id, threshold, updated_at) values ('jev', 0.9, current_timestamp)")
        try {
            val e =
                kotlin.test.assertFailsWith<IllegalStateException> {
                    ctx.getBean(EngineRunner::class.java).checkEntryThreshold() // 기본 규칙의 0.8 < 0.9
                }
            assertTrue(e.message!!.contains("withhold threshold"))
        } finally {
            jdbc.update("delete from judgment_threshold")
        }
        ctx.getBean(EngineRunner::class.java).checkEntryThreshold() // 기준값이 없으면 시작할 수 있다(상태에 이유가 남는다)
    }
}
