package com.traid.support.ollama

import com.traid.support.http.HttpClients
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import java.time.Duration

/** 판정은 같은 입력에 같은 답이 나와야 하므로 temperature 0, 생각 모드는 끈다. */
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
