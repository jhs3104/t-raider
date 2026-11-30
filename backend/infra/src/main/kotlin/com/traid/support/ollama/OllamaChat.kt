package com.traid.support.ollama

import com.traid.support.http.HttpClients
import org.springframework.ai.chat.messages.SystemMessage
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.ollama.OllamaChatModel
import org.springframework.ai.ollama.api.OllamaApi
import org.springframework.ai.ollama.api.OllamaChatOptions
import org.springframework.core.retry.RetryPolicy
import org.springframework.core.retry.RetryTemplate
import tools.jackson.databind.JsonNode
import java.time.Duration

/**
 * 판정은 같은 입력에 같은 답이 나와야 하므로 temperature 0, 생각 모드는 끈다.
 * Spring AI 재시도는 끈다(ADR-0023): 기본값(10번)이면 LocalLlmGate의 대기열과 latency_ms 측정이 어긋나고, 다시 할지는 호출자 규칙이 정한다.
 */
object OllamaChat {
    val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(60)
    private const val KEEP_ALIVE = "30m"

    fun client(
        baseUrl: String,
        readTimeout: Duration,
    ): OllamaChatModel =
        OllamaChatModel
            .builder()
            .ollamaApi(
                OllamaApi
                    .builder()
                    .baseUrl(baseUrl.trimEnd('/'))
                    .restClientBuilder(HttpClients.restClientBuilder(readTimeout))
                    .build(),
            ).retryTemplate(RetryTemplate(RetryPolicy.withMaxRetries(0)))
            .build()

    fun call(
        client: OllamaChatModel,
        model: String,
        system: String,
        user: Any,
        format: Map<String, Any>,
        gate: LocalLlmGate,
        priority: LlmPriority,
    ): JsonNode = HttpClients.json.readTree(callRaw(client, model, system, user, format, gate, priority))

    fun callRaw(
        client: OllamaChatModel,
        model: String,
        system: String,
        user: Any,
        format: Map<String, Any>,
        gate: LocalLlmGate,
        priority: LlmPriority,
    ): String {
        val options =
            OllamaChatOptions
                .builder()
                .model(model)
                .temperature(0.0)
                .keepAlive(KEEP_ALIVE)
                .disableThinking()
                .format(format)
                .build()
        val prompt = Prompt(listOf(SystemMessage(system), UserMessage(HttpClients.json.writeValueAsString(user))), options)
        val response = gate.call(priority) { client.call(prompt) }
        // OllamaChatModel은 응답에 message가 없어도 ""를 돌려준다. 바꾸기 전처럼 내용 없음으로 실패시킨다.
        return response.result
            ?.output
            ?.text
            ?.takeIf { it.isNotEmpty() } ?: error("Ollama response has no content")
    }
}
