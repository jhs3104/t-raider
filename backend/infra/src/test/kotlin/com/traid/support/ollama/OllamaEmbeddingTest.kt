package com.traid.support.ollama

import com.traid.support.http.HttpClients
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.ai.document.Document
import org.springframework.ai.embedding.TokenCountBatchingStrategy
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** ADR-0030 2절: 임베딩도 스타터 없이 조립하고, 재시도 없이 LocalLlmGate를 지난다. 등급은 P1이다(ADR-0031 4절). */
class OllamaEmbeddingTest {
    private lateinit var server: MockWebServer
    private val gate = LocalLlmGate()

    @BeforeEach
    fun start() {
        server = MockWebServer().apply { start() }
    }

    @AfterEach
    fun stop() {
        server.shutdown()
    }

    /** bge-m3 차원(1024)의 벡터. 앞 칸만 값이 있다. */
    private fun vec(vararg head: Double) = head.toList() + List(OllamaEmbedding.DIMENSIONS - head.size) { 0.0 }

    private fun ok(vararg vectors: List<Double>) =
        MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(HttpClients.json.writeValueAsString(mapOf("model" to "bge-m3", "embeddings" to vectors.toList())))

    private fun model(g: LocalLlmGate = gate) = OllamaEmbedding.model(server.url("/").toString(), "bge-m3", g)

    @Test
    fun sendsModelInputListAndKeepAliveToApiEmbed() {
        server.enqueue(ok(vec(0.1, 0.2), vec(0.3, 0.4)))

        val out = model().embed(listOf("4분기 영업이익 10조", "실적 서프라이즈"))

        assertContentEquals(floatArrayOf(0.1f, 0.2f), out[0].copyOf(2))
        assertContentEquals(floatArrayOf(0.3f, 0.4f), out[1].copyOf(2))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/embed", request.path)
        val sent = HttpClients.json.readTree(request.body.readUtf8())
        assertEquals("bge-m3", sent.get("model").asString())
        assertEquals(listOf("4분기 영업이익 10조", "실적 서프라이즈"), sent.get("input").values().map { it.asString() })
        assertEquals("30m", sent.get("keep_alive").asString())
        // Spring AI가 더 보내는 키는 빈 options 하나다.
        assertEquals(setOf("model", "input", "keep_alive", "options"), sent.propertyNames().toSet())
        assertTrue(sent.get("options").isEmpty)
    }

    @Test
    fun documentsAndSingleQueriesUseTheSameModelAndKeepAlive() {
        server.enqueue(ok(vec(1.0)))
        server.enqueue(ok(vec(0.0, 1.0)))
        val m = model()

        m.embed(listOf(Document.builder().text("문서").build()), null, TokenCountBatchingStrategy())
        m.embed("검색어")

        repeat(2) {
            val sent = HttpClients.json.readTree(server.takeRequest().body.readUtf8())
            assertEquals("bge-m3", sent.get("model").asString())
            assertEquals("30m", sent.get("keep_alive").asString())
        }
        assertEquals(1024, m.dimensions())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aServerErrorFailsOnceWithoutRetrying() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        server.enqueue(ok(vec(0.1)))

        assertFailsWith<RuntimeException> { model().embed("제목") }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun aSuccessfulResponseWithMissingOrWrongSizedEmbeddingsFails() {
        val bad =
            listOf(
                "empty" to ok(),
                "fewer than input" to ok(vec(0.1)),
                "wrong dimension" to ok(listOf(0.1, 0.2), listOf(0.3, 0.4)),
            )
        for ((name, response) in bad) {
            server.enqueue(response)
            val e = assertFailsWith<IllegalStateException>(name) { model().embed(listOf("제목 하나", "제목 둘")) }
            assertTrue(e.message!!.startsWith("Ollama embeddings"), name)
        }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun callsWaitBehindHigherPriorityWorkAtP1() {
        val clock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC)
        val g = LocalLlmGate(clock)
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            pool.submit {
                g.call(LlmPriority.P0) {
                    holding.countDown()
                    release.await()
                }
            }
            assertTrue(holding.await(5, TimeUnit.SECONDS))
            server.enqueue(ok(vec(0.5)))
            val embedding = pool.submit<FloatArray> { model(g).embed("제목") }
            val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
            while (g.backlog().waiting[LlmPriority.P1] != 1 && System.nanoTime() < deadline) Thread.sleep(10)

            assertEquals(mapOf(LlmPriority.P1 to 1), g.backlog().waiting)
            assertEquals(0, server.requestCount)
            release.countDown()
            assertContentEquals(floatArrayOf(0.5f), embedding.get(5, TimeUnit.SECONDS).copyOf(1))
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }
}
