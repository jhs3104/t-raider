package com.traid.support.ollama

import com.traid.support.http.HttpClients
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.ResourceAccessException
import java.net.http.HttpTimeoutException
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** ADR-0023: Spring AI로 바꿔도 RestClient로 직접 보내던 것과 같은 요청을 보낸다. */
class OllamaChatTest {
    private lateinit var server: MockWebServer
    private val gate = LocalLlmGate()
    private val format = mapOf("type" to "object", "properties" to mapOf("a" to mapOf("type" to "integer")), "required" to listOf("a"))
    private val user = mapOf("symbol" to "005930", "n" to 1)

    @BeforeEach
    fun start() {
        server = MockWebServer().apply { start() }
    }

    @AfterEach
    fun stop() {
        server.shutdown()
    }

    private fun ok(content: String) =
        MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(
                HttpClients.json.writeValueAsString(
                    mapOf(
                        "model" to "qwen3:30b",
                        "created_at" to "2026-11-30T00:00:00Z",
                        "message" to mapOf("role" to "assistant", "content" to content),
                        "done" to true,
                        "done_reason" to "stop",
                    ),
                ),
            )

    private fun call(readTimeout: Duration = OllamaChat.DEFAULT_TIMEOUT): String {
        val client = OllamaChat.client(server.url("/").toString(), readTimeout)
        return OllamaChat.callRaw(client, "qwen3:30b", "SYS", user, format, gate, LlmPriority.P0)
    }

    @Test
    fun sendsTheSameRequestAsTheDirectRestClientCall() {
        server.enqueue(ok("""{"a":1}"""))

        assertEquals("""{"a":1}""", call())

        val request = server.takeRequest()
        assertEquals("/api/chat", request.path)
        val sent = HttpClients.json.readTree(request.body.readUtf8())
        // 직접 호출하던 때의 본문. temperature는 0과 0.0이 같은 값이므로 숫자로 비교한다.
        val before =
            HttpClients.json.readTree(
                """{"model":"qwen3:30b","stream":false,"think":false,"keep_alive":"30m","options":{"temperature":0},""" +
                    """"format":{"type":"object","properties":{"a":{"type":"integer"}},"required":["a"]},""" +
                    """"messages":[{"role":"system","content":"SYS"},{"role":"user","content":"{\"symbol\":\"005930\",\"n\":1}"}]}""",
            )
        for (key in listOf("model", "stream", "think", "keep_alive", "format", "messages")) {
            assertEquals(before.get(key), sent.get(key), key)
        }
        assertEquals(0.0, sent.get("options").get("temperature").asDouble())
        assertEquals(setOf("temperature"), sent.get("options").propertyNames().toSet())
        // Spring AI가 더 보내는 키. 도구를 등록하지 않으므로 빈 배열이다.
        assertEquals(before.propertyNames().toSet() + "tools", sent.propertyNames().toSet())
        assertTrue(sent.get("tools").isEmpty)
    }

    @Test
    fun aResponseWithoutMessageFails() {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"model":"qwen3:30b","created_at":"2026-11-30T00:00:00Z","done":true}"""),
        )

        val e = assertFailsWith<IllegalStateException> { call() }
        assertEquals("Ollama response has no content", e.message)
    }

    @Test
    fun aServerErrorIsNotRetried() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        server.enqueue(ok("""{"a":1}"""))

        assertFailsWith<Exception> { call() }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aReadTimeoutStaysAResourceAccessExceptionCausedByHttpTimeout() {
        server.enqueue(ok("""{"a":1}""").setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val e = assertFailsWith<ResourceAccessException> { call(Duration.ofMillis(300)) }
        // JdkClientHttpRequestFactory는 읽기 시간 초과를 SocketTimeoutException이 아니라 HttpTimeoutException으로 낸다. Spring AI로 바꾸기 전과 같다.
        assertTrue(generateSequence<Throwable>(e) { it.cause }.any { it is HttpTimeoutException })
        assertEquals(1, server.requestCount)
    }
}
