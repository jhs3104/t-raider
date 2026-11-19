package com.traid.engine

import com.traid.trading.command.application.Broker
import com.traid.trading.command.application.PaperBroker
import com.traid.trading.command.application.RunTradingCycle
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EngineContextTest {
    @TempDir lateinit var dir: Path

    private fun boot(vararg args: String): ConfigurableApplicationContext =
        SpringApplicationBuilder(EngineApplication::class.java)
            .profiles("fake")
            .run(
                "--traid.trading.autostart=false",
                "--traid.trading.stop-file=${dir.resolve("STOP")}",
                "--traid.toss.client-id=",
                "--traid.toss.client-secret=",
                *args,
            )

    private fun rootMessage(e: Throwable): String = generateSequence(e) { it.cause }.mapNotNull { it.message }.joinToString(" | ")

    @Test
    fun bootsOnlyTheTradingBeansAndNoAppSchedulersOrWebServer() {
        boot().use { ctx ->
            // trading 빈은 있다
            assertNotNull(ctx.getBean(RunTradingCycle::class.java))
            assertNotNull(ctx.getBean(EngineRunner::class.java))
            // 주문 포트 구현은 PaperBroker 하나다
            val brokers = ctx.getBeansOfType(Broker::class.java)
            assertEquals(1, brokers.size)
            assertTrue(brokers.values.single() is PaperBroker)
            // app의 수집기, 판정기, 스케줄러는 없다
            listOf(
                "com.traid.news.infra.CollectArticlesScheduler",
                "com.traid.judgment.infra.JudgeScheduler",
                "com.traid.evaluation.infra.EvaluationScheduler",
                "com.traid.insight.infra.InsightScheduler",
                "com.traid.support.config.SchedulingConfig",
            ).forEach { name ->
                assertTrue(ctx.getBeanNamesForType(Class.forName(name)).isEmpty(), "$name must not be in the engine context")
            }
            // 웹 서버는 없다
            assertFalse(ctx.javaClass.name.contains("Web"), "no web application context: ${ctx.javaClass.name}")
        }
    }

    @Test
    fun withoutTossCredentialsTheEngineStartsButSaysWhyItPlacesNoEntries() {
        boot().use { ctx ->
            val runner = ctx.getBean(EngineRunner::class.java)
            assertTrue(runner.startup().clean)
            runner.tick()
            val status = ctx.getBean(com.traid.trading.infra.persistence.JdbcEngineStatusStore::class.java).find()!!
            assertEquals(false, status.tossConfigured)
            assertTrue(status.entriesDisabledReason!!.contains("Toss"))
            assertNotNull(status.heartbeatAt)
            assertNotNull(status.rulesHash)
        }
    }

    @Test
    fun aNonPaperModeRefusesToStart() {
        for (mode in listOf("live", "real", "paper-live", "LIVE")) {
            val e = assertFailsWith<Exception>("mode $mode") { boot("--traid.trading.mode=$mode") }
            assertTrue(rootMessage(e).contains("'paper' is allowed"), rootMessage(e))
        }
    }

    @Test
    fun paperInAnyCaseIsAccepted() {
        boot("--traid.trading.mode=PAPER").close()
    }

    @Test
    fun aBadOrMissingRulesFileRefusesToStart() {
        val bad = dir.resolve("bad.yml").also { Files.writeString(it, "version: v1\nprimaryModel: jev\nexit:\n  stopLossPct: 5\n") }
        assertTrue(rootMessage(assertFailsWith<Exception> { boot("--TRADING_RULES_FILE=$bad") }).contains("Engine refuses to start"))
        val missing = dir.resolve("missing.yml")
        assertTrue(rootMessage(assertFailsWith<Exception> { boot("--TRADING_RULES_FILE=$missing") }).contains("TRADING_RULES_FILE"))
        val unknownKey = dir.resolve("unknown.yml").also { Files.writeString(it, "version: v1\nprimaryModel: jev\nleverage: 3\n") }
        assertTrue(rootMessage(assertFailsWith<Exception> { boot("--TRADING_RULES_FILE=$unknownKey") }).contains("unknown key"))
    }
}
