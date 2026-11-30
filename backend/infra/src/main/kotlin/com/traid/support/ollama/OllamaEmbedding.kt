package com.traid.support.ollama

import com.traid.support.http.HttpClients
import org.springframework.ai.document.Document
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.embedding.EmbeddingOptions
import org.springframework.ai.embedding.EmbeddingRequest
import org.springframework.ai.embedding.EmbeddingResponse
import org.springframework.ai.ollama.OllamaEmbeddingModel
import org.springframework.ai.ollama.api.OllamaApi
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions
import java.time.Duration

/**
 * 제목 임베딩(ADR-0030 2절). OllamaChat처럼 스타터 없이 조립하고 스프링 빈으로 두지 않는다.
 * OllamaEmbeddingModel(2.0.3)은 RetryTemplate을 쓰지 않아 실패하면 한 번에 끝난다. 다시 할지는 묶기 순환이 정한다.
 */
object OllamaEmbedding {
    /** bge-m3의 차원. news_embedding.embedding vector(1024)와 같아야 한다. */
    const val DIMENSIONS = 1024
    private const val KEEP_ALIVE = "30m"

    fun model(
        baseUrl: String,
        model: String,
        gate: LocalLlmGate,
        readTimeout: Duration = OllamaChat.DEFAULT_TIMEOUT,
    ): EmbeddingModel {
        val options =
            OllamaEmbeddingOptions
                .builder()
                .model(model)
                .keepAlive(KEEP_ALIVE)
                .build()
        val ollama =
            OllamaEmbeddingModel
                .builder()
                .ollamaApi(
                    OllamaApi
                        .builder()
                        .baseUrl(baseUrl.trimEnd('/'))
                        .restClientBuilder(HttpClients.restClientBuilder(readTimeout))
                        .build(),
                ).options(options)
                .build()
        // 그림자 단계에서는 테마와 같은 P5: 엔진이 쓰는 의견·공시 판정·분위기를 앞지르지 않는다(ADR-0030 2절).
        return GatedEmbeddingModel(ollama, options, gate, LlmPriority.P5, DIMENSIONS)
    }
}

/**
 * PgVectorStore는 add·similaritySearch 안에서 임베딩 모델을 직접 부르므로, 호출마다 LocalLlmGate를 지나게 감싼다.
 * 요청 옵션은 늘 options로 바꾼다: PgVectorStore가 넘기는 빈 EmbeddingOptions로는 keep_alive가 빠진다.
 */
class GatedEmbeddingModel(
    private val delegate: EmbeddingModel,
    private val options: EmbeddingOptions,
    private val gate: LocalLlmGate,
    private val priority: LlmPriority,
    private val dimensions: Int,
) : EmbeddingModel {
    override fun call(request: EmbeddingRequest): EmbeddingResponse {
        val response = gate.call(priority) { delegate.call(EmbeddingRequest(request.instructions, options)) }
        // 200이어도 개수나 차원이 틀리면 실패시킨다. 그대로 두면 다른 기사의 벡터를 잘못 짝짓거나 넣기에서 늦게 깨진다.
        check(response.results.size == request.instructions.size) {
            "Ollama embeddings count ${response.results.size} != input ${request.instructions.size}"
        }
        response.results.forEach {
            check(it.output.size == dimensions) { "Ollama embeddings dimension ${it.output.size} != $dimensions" }
        }
        return response
    }

    override fun embed(document: Document): FloatArray = embed(document.text ?: error("document has no text"))

    /** 기본 구현은 차원을 알려고 모델을 한 번 부른다. */
    override fun dimensions(): Int = dimensions
}
