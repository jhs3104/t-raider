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
                "com.traid.news.infra.scheduler.CollectArticlesScheduler",
                "com.traid.judgment.infra.scheduler.JudgeScheduler",
                "com.traid.evaluation.infra.scheduler.EvaluationScheduler",
                "com.traid.insight.infra.scheduler.InsightScheduler",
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

    /** 분위기 관문과 나스닥 반감을 함께 켜면 같은 나스닥 등락으로 두 번 줄인다. 엔진은 시작하지 않는다 (ADR-0021 10절). */
    @Test
    fun theMoodGateTogetherWithNasdaqHalvingRefusesToStart() {
        val both =
            dir.resolve("both.yml").also {
                Files.writeString(
                    it,
                    "version: v1\nprimaryModel: jev\nopinion:\n  enabled: true\n  model: \"ollama:qwen3:30b\"\n" +
                        "moodGate:\n  enabled: true\nsizing:\n  nasdaqHalving:\n    enabled: true\n",
                )
            }
        val message = rootMessage(assertFailsWith<Exception> { boot("--TRADING_RULES_FILE=$both") })
        assertTrue(message.contains("Engine refuses to start"), message)
        assertTrue(message.contains("nasdaqHalving"), message)
    }

    /** 출고 규칙 파일(의견 경로와 분위기 관문이 켜짐)로 엔진이 뜨고, 의견과 분위기는 계약 뷰로만 읽는다. */
    @Test
    fun theShippedRulesWithTheOpinionPathBootAndReadTheContractViews() {
        boot().use { ctx ->
            val rules = ctx.getBean(com.traid.trading.infra.file.LoadedRules::class.java).rules
            assertTrue(rules.opinion.enabled && rules.moodGate.enabled)
            val now = java.time.Instant.now()
            assertEquals(
                emptyList(),
                ctx.getBean(com.traid.trading.infra.persistence.ViewOpinionSource::class.java).opinions(now.minusSeconds(1800), now),
            )
            assertEquals(emptyList(), ctx.getBean(com.traid.trading.infra.persistence.ViewMoodSource::class.java).moods(now))
        }
    }
}
