package com.traid.news.query

/** cluster-v2(ADR-0030)가 꺼진 이유. */
enum class EmbeddingClusteringOffReasonView {
    FAKE_PROFILE,
    OLLAMA_NOT_CONFIGURED,
    EMBEDDING_MODEL_NOT_CONFIGURED,

    /** 설정한 임베딩 모델이 cluster-v2의 모델(bge-m3)과 다르다. */
    EMBEDDING_MODEL_MISMATCH,
    NOT_POSTGRESQL,
    VECTOR_EXTENSION_MISSING,
    EMBEDDING_TABLE_MISSING,
    DATABASE_CHECK_FAILED,
}

data class EmbeddingClusteringStatusView(
    val algorithmVersion: String,
    /** 예: ollama:bge-m3. 모델 설정이 비면 null. */
    val modelId: String?,
    val enabled: Boolean,
    val offReason: EmbeddingClusteringOffReasonView?,
)

interface EmbeddingClusteringQuery {
    fun status(): EmbeddingClusteringStatusView
}
