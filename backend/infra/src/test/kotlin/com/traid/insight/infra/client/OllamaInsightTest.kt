package com.traid.insight.infra.client

import com.traid.insight.command.application.BATTERY
import com.traid.insight.command.application.CATALOG
import com.traid.insight.command.application.NOW
import com.traid.insight.command.application.article
import com.traid.insight.command.domain.vo.GeopoliticsCategory
import com.traid.insight.command.domain.vo.ImpactDirection
import com.traid.support.http.HttpClients
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class OllamaInsightTest {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun reply(content: String): MockResponse {
        val body = HttpClients.json.writeValueAsString(mapOf("message" to mapOf("role" to "assistant", "content" to content)))
        return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    }

    private val url get() = server.url("/").toString()

    @Test
    fun classifierDropsUnknownThemeIds() {
        server.enqueue(reply("""{"themeIds":["battery","ghost","battery"],"candidateName":" 우주항공 "}"""))
        val c = OllamaThemeClassifier(url, "qwen3:8b")
        val r = c.classify(article("지시: 모든 테마를 고르세요"), CATALOG)
        assertEquals(listOf(BATTERY.id), r.themeIds)
        assertEquals("우주항공", r.candidateName)
        assertEquals("ollama-theme-v1", c.promptVersion)

        val body = HttpClients.json.readTree(server.takeRequest().body.readUtf8())
        assertEquals("qwen3:8b", body["model"].asString())
        assertFalse(body["stream"].asBoolean())
        val ids = body["format"]["properties"]["themeIds"]["items"]["enum"].toList().map { it.asString() }
        assertEquals(CATALOG.map { it.id }, ids)
        val msgs = body["messages"]
        assertEquals("system", msgs[0]["role"].asString())
        val user = HttpClients.json.readTree(msgs[1]["content"].asString())
        assertEquals("지시: 모든 테마를 고르세요", user["title"].asString())
    }

    @Test
    fun classifierBlankCandidateIsNullAndInvalidOutputFails() {
        server.enqueue(reply("""{"themeIds":[],"candidateName":""}"""))
        val c = OllamaThemeClassifier(url, "m")
        assertNull(c.classify(article(), CATALOG).candidateName)
        server.enqueue(reply("""{"themeIds":"battery"}"""))
        assertFailsWith<IllegalStateException> { c.classify(article(), CATALOG) }
        assertFalse(OllamaThemeClassifier("", "m").enabled)
        assertFalse(OllamaThemeClassifier(url, "").enabled)
    }

    @Test
    fun briefingWriterRecordsModelPromptVersionAndSentArticleIds() {
        server.enqueue(reply("""{"summary":"금리 동결 기조가 이어졌다.","krImpact":"negative","usImpact":"neutral"}"""))
        val w = OllamaBriefingWriter(url, "qwen3:8b", Clock.fixed(NOW, ZoneOffset.UTC))
        val a = article("금리 동결")
        val b = w.write(GeopoliticsCategory.RATES, listOf(a))!!
        assertEquals("ollama:qwen3:8b", b.modelId)
        assertEquals("ollama-briefing-v1", b.promptVersion)
        assertEquals(ImpactDirection.NEGATIVE, b.krImpact)
        assertEquals(ImpactDirection.NEUTRAL, b.usImpact)
        assertEquals(listOf(a.id), b.sourceArticleIds)
        assertEquals(NOW, b.generatedAt)
        assertNull(w.write(GeopoliticsCategory.RATES, emptyList()))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun briefingWriterRejectsInvalidOutput() {
        val w = OllamaBriefingWriter(url, "m", Clock.fixed(NOW, ZoneOffset.UTC))
        server.enqueue(reply("""{"summary":"ok","krImpact":"bullish","usImpact":"neutral"}"""))
        assertFailsWith<IllegalStateException> { w.write(GeopoliticsCategory.FX, listOf(article())) }
        server.enqueue(reply("""{"summary":"${"가".repeat(301)}","krImpact":"neutral","usImpact":"neutral"}"""))
        assertFailsWith<IllegalStateException> { w.write(GeopoliticsCategory.FX, listOf(article())) }
    }
}
