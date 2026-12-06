package com.traid.engine

import com.traid.trading.command.application.Broker
import com.traid.trading.command.application.PaperBroker
import com.traid.trading.command.application.RunTradingCycle
import com.traid.trading.command.domain.vo.PaperBook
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
            assertNotNull(ctx.getBean(RunTradingCycle::class.java))
            assertNotNull(ctx.getBean(EngineRunner::class.java))
            val brokers = ctx.getBeansOfType(Broker::class.java)
            assertEquals(1, brokers.size)
            assertTrue(brokers.values.single() is PaperBroker)
            listOf(
                "com.traid.news.infra.scheduler.CollectArticlesScheduler",
                "com.traid.judgment.infra.scheduler.JudgeScheduler",
                "com.traid.evaluation.infra.scheduler.EvaluationScheduler",
                "com.traid.insight.infra.scheduler.InsightScheduler",
                "com.traid.support.config.SchedulingConfig",
                // ADR-0030: 사건 묶기 cluster-v2와 Spring AI 임베딩·벡터 저장소는 app에서만 돈다.
                "com.traid.news.infra.config.EmbeddingClusteringProvider",
                "com.traid.news.infra.query.EmbeddingClusteringQueryAdapter",
                "com.traid.news.infra.scheduler.ClusterArticlesByEmbeddingScheduler",
                "org.springframework.ai.embedding.EmbeddingModel",
                "org.springframework.ai.vectorstore.VectorStore",
                "org.springframework.ai.chat.model.ChatModel",
            ).forEach { name ->
                assertTrue(ctx.getBeanNamesForType(Class.forName(name)).isEmpty(), "$name must not be in the engine context")
            }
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

    /** ADR-0021 10절: 분위기 관문과 나스닥 반감을 함께 켜면 같은 등락으로 두 번 줄이므로 엔진은 시작하지 않는다. */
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

    @Test
    fun theShippedRulesBootWithTheChartPathsAndTheTrendGateOn() {
        boot().use { ctx ->
            val rules = ctx.getBean(com.traid.trading.infra.file.LoadedRules::class.java).rules
            assertEquals("2026-12-05.2", rules.version)
            assertTrue(rules.breakout.enabled && rules.pullback.enabled && rules.marketTrendGate.enabled)
            assertFalse(rules.entry.enabled || rules.opinion.enabled || rules.moodGate.enabled || rules.rebound.enabled)
            assertNotNull(ctx.getBean(com.traid.trading.infra.client.TossIndexCloses::class.java))
            assertTrue(ctx.getBean(EngineRunner::class.java).startup().clean)
        }
    }

    @Test
    fun theShippedRulesTurnTheNewsGateOnAndTheEngineReadsTheJudgmentViewAndWritesTheBlockTable() {
        boot().use { ctx ->
            val rules = ctx.getBean(com.traid.trading.infra.file.LoadedRules::class.java).rules
            assertEquals(
                com.traid.trading.command.domain.vo
                    .EntryNewsGate(enabled = true),
                rules.entryNewsGate,
            )
            val now = java.time.Instant.now()
            assertEquals(
                emptyList(),
                ctx
                    .getBean(com.traid.trading.infra.persistence.ViewJudgmentSource::class.java)
                    .recentJudgments(now.minus(rules.entryNewsGate.window), now),
            )
            val store = ctx.getBean(com.traid.trading.infra.persistence.JdbcNewsGateBlockStore::class.java)
            val jdbc = ctx.getBean(org.springframework.jdbc.core.JdbcTemplate::class.java)
            jdbc.update("delete from trading_news_gate_block")
            val block =
                com.traid.trading.command.domain.vo.NewsGateBlock(
                    now,
                    com.traid.trading.command.domain.vo.OrderIntent(
                        PaperBook.RULES,
                        "entry.breakout",
                        com.traid.trading.command.domain.vo.OrderKind.ENTRY,
                        com.traid.common.Symbol("005930"),
                        com.traid.common.Market.KR,
                        com.traid.trading.command.domain.vo.Side.BUY,
                        3,
                        java.math.BigDecimal("70000"),
                        java.math.BigDecimal("70000"),
                        java.math.BigDecimal("210000"),
                        com.traid.trading.command.domain.vo
                            .InputSnapshot(now, mapOf("hitId" to "breakout:005930:2026-12-04")),
                    ),
                    java.time.LocalDate.of(2026, 12, 4),
                    "opinion_sell",
                    com.traid.trading.command.domain.vo
                        .NewsGateEvidence("op-1", "ollama:qwen3:30b", "opinion-v3", java.math.BigDecimal("0.9"), now),
                    rules.version,
                )
            repeat(2) { store.record(block) }
            assertEquals(1, jdbc.queryForObject("select count(*) from trading_news_gate_block", Int::class.java))
            assertEquals(
                "opinion_sell",
                store
                    .blocked(listOf(com.traid.common.Symbol("005930")))
                    .single()
                    .reason,
            )
            jdbc.update("delete from trading_news_gate_block")
        }
    }

    @Test
    fun aRulesFileThatTurnsTheReboundPathOnRefusesToStart() {
        val rulesFile = TestRulesFiles.shippedPlus("rebound:\n  enabled: true\n")
        val message = rootMessage(assertFailsWith<Exception> { boot("--TRADING_RULES_FILE=$rulesFile") })
        assertTrue(message.contains("Engine refuses to start"), message)
        assertTrue(message.contains("rebound.enabled is backtest-only"), message)
    }

    @Test
    fun rulesWithTheOpinionPathAndTheMoodGateOnBootAndReadTheContractViews() {
        val rulesFile = TestRulesFiles.shippedWithEnabled("opinion", "moodGate")
        boot("--TRADING_RULES_FILE=$rulesFile").use { ctx ->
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
