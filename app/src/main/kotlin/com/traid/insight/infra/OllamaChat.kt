package com.traid.insight.infra

import com.traid.support.http.HttpClients
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import java.time.Duration

/** Ollama /api/chat 호출 한 번. format에 JSON 스키마를 주고, 응답 content를 JSON으로 읽어 돌려준다. */
internal object OllamaChat {
    val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(60)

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
    ): JsonNode {
        val body =
            mapOf(
                "model" to model,
                "stream" to false,
                "format" to format,
                "messages" to
                    listOf(
                        mapOf("role" to "system", "content" to system),
                        mapOf("role" to "user", "content" to HttpClients.json.writeValueAsString(user)),
                    ),
            )
        val response =
            client
                .post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode::class.java)
        val content = response?.get("message")?.get("content")?.asString() ?: error("Ollama response has no content")
        return HttpClients.json.readTree(content)
    }
}
