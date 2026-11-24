package com.traid.support.ollama

import com.traid.support.http.HttpClients
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import java.time.Duration

/**
 * Ollama /api/chat 호출 한 번. format에 JSON 스키마를 주고, 응답 content를 JSON으로 읽어 돌려준다.
 * 판정은 같은 입력에 같은 답이 나와야 하므로 temperature 0으로 부르고, 생각 모드(qwen3 등)는 끈다.
 * keep_alive로 모델을 메모리에 남겨 판정마다 다시 올리지 않는다.
 * 호출은 모두 [LocalLlmGate]를 지난다(한 번에 하나, 등급 순서, ADR-0021 12절).
 */
object OllamaChat {
    val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(60)
    private const val KEEP_ALIVE = "30m"

    fun client(
        baseUrl: String,
        readTimeout: Duration,
    ): RestClient = HttpClients.restClient(baseUrl, readTimeout)

    fun call(
        client: RestClient,
        model: String,
        system: String,
        user: Any,
        format: Map<String, Any>,
        gate: LocalLlmGate,
        priority: LlmPriority,
    ): JsonNode = HttpClients.json.readTree(callRaw(client, model, system, user, format, gate, priority))

    /** [call]과 같지만 응답 content를 읽지 않고 글자 그대로 돌려준다. JSON으로 읽히는지는 부르는 쪽이 판단한다(에이전트의 버린 출력 기록). */
    fun callRaw(
        client: RestClient,
        model: String,
        system: String,
        user: Any,
        format: Map<String, Any>,
        gate: LocalLlmGate,
        priority: LlmPriority,
    ): String {
        val body =
            mapOf(
                "model" to model,
                "stream" to false,
                "think" to false,
                "keep_alive" to KEEP_ALIVE,
                "options" to mapOf("temperature" to 0),
                "format" to format,
                "messages" to
                    listOf(
                        mapOf("role" to "system", "content" to system),
                        mapOf("role" to "user", "content" to HttpClients.json.writeValueAsString(user)),
                    ),
            )
        val response =
            gate.call(priority) {
                client
                    .post()
                    .uri("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode::class.java)
            }
        return response?.get("message")?.get("content")?.asString() ?: error("Ollama response has no content")
    }
}
