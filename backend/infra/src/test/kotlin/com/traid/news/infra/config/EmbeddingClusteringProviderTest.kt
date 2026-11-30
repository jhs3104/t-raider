package com.traid.news.infra.config

import com.traid.news.query.EmbeddingClusteringOffReasonView
import com.traid.support.ollama.LocalLlmGate
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** ADR-0030 5절: 켤 수 없으면 이유를 내놓는다. 설정 단계에서 꺼지면 DB를 보지 않는다. */
class EmbeddingClusteringProviderTest {
    private val jdbc = mockk<JdbcTemplate>()

    private fun provider(
        fake: Boolean = false,
        baseUrl: String = "http://127.0.0.1:9",
        model: String = "bge-m3",
    ) = EmbeddingClusteringProvider(fake, baseUrl, model, jdbc, LocalLlmGate()) { error("not built when off") }

    @Test
    fun offReasonsDecidedFromSettings() {
        assertEquals(EmbeddingClusteringOffReasonView.FAKE_PROFILE, provider(fake = true).offReason())
        assertEquals(EmbeddingClusteringOffReasonView.OLLAMA_NOT_CONFIGURED, provider(baseUrl = " ").offReason())
        assertEquals(EmbeddingClusteringOffReasonView.EMBEDDING_MODEL_NOT_CONFIGURED, provider(model = "").offReason())
        verify(exactly = 0) { jdbc.execute(any<org.springframework.jdbc.core.ConnectionCallback<Any>>()) }
    }

    /** cluster-v2의 벡터는 bge-m3로만 만든다. 다른 모델이면 algorithm_version과 어긋나므로 끈다(바꾸려면 cluster-v3). */
    @Test
    fun aDifferentEmbeddingModelTurnsClusterV2Off() {
        val p = provider(model = "nomic-embed-text")

        assertEquals(EmbeddingClusteringOffReasonView.EMBEDDING_MODEL_MISMATCH, p.offReason())
        assertNull(p.useCase())
        assertEquals("ollama:nomic-embed-text", p.modelId)
    }
}
