package com.traid.news.infra.config

import com.traid.news.command.application.ClusterArticlesByEmbeddingUseCase
import com.traid.news.command.application.TitleEmbeddingStore
import com.traid.news.command.domain.service.EmbeddingClusterPolicyService
import com.traid.news.infra.persistence.PgVectorTitleEmbeddingStore
import com.traid.news.query.EmbeddingClusteringOffReasonView
import com.traid.news.query.EmbeddingClusteringOffReasonView.DATABASE_CHECK_FAILED
import com.traid.support.ollama.LocalLlmGate
import com.traid.support.ollama.OllamaEmbedding
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate

/**
 * cluster-v2(ADR-0030 5절)를 켤 수 있는지 처음 물을 때 한 번 보고, 켤 수 있으면 그때 유스케이스를 조립한다.
 * Spring AI 객체는 빈으로 두지 않는다. DB를 확인하지 못한 경우만 다음에 다시 본다.
 */
class EmbeddingClusteringProvider(
    private val fakeProfile: Boolean,
    private val ollamaBaseUrl: String,
    private val embeddingModel: String,
    private val jdbc: JdbcTemplate,
    private val gate: LocalLlmGate,
    private val build: (TitleEmbeddingStore) -> ClusterArticlesByEmbeddingUseCase,
) {
    private val log = LoggerFactory.getLogger(EmbeddingClusteringProvider::class.java)

    /** 예: ollama:bge-m3. 모델 설정이 비면 null. */
    val modelId: String? = embeddingModel.takeIf { it.isNotBlank() }?.let { "ollama:$it" }

    private class State(
        val offReason: EmbeddingClusteringOffReasonView?,
        val useCase: ClusterArticlesByEmbeddingUseCase?,
    )

    @Volatile private var state: State? = null

    /** 켜져 있으면 null. */
    fun offReason(): EmbeddingClusteringOffReasonView? = state().offReason

    /** 꺼져 있으면 null. */
    fun useCase(): ClusterArticlesByEmbeddingUseCase? = state().useCase

    private fun state(): State {
        state?.let { return it }
        synchronized(this) {
            state?.let { return it }
            val reason = decideOffReason()
            val built =
                if (reason == null) {
                    val model = OllamaEmbedding.model(ollamaBaseUrl, embeddingModel, gate)
                    State(null, build(PgVectorTitleEmbeddingStore(jdbc, model, modelId!!)))
                } else {
                    log.info("cluster-v2 is off: {}", reason)
                    State(reason, null)
                }
            if (reason != DATABASE_CHECK_FAILED) state = built
            return built
        }
    }

    private fun decideOffReason(): EmbeddingClusteringOffReasonView? =
        when {
            fakeProfile -> EmbeddingClusteringOffReasonView.FAKE_PROFILE
            ollamaBaseUrl.isBlank() -> EmbeddingClusteringOffReasonView.OLLAMA_NOT_CONFIGURED
            embeddingModel.isBlank() -> EmbeddingClusteringOffReasonView.EMBEDDING_MODEL_NOT_CONFIGURED
            embeddingModel != EmbeddingClusterPolicyService.EMBEDDING_MODEL -> EmbeddingClusteringOffReasonView.EMBEDDING_MODEL_MISMATCH
            else -> databaseOffReason()
        }

    private fun databaseOffReason(): EmbeddingClusteringOffReasonView? =
        try {
            val product = jdbc.execute(ConnectionCallback { it.metaData.databaseProductName })
            val hasVector = { jdbc.queryForObject("select count(*) from pg_extension where extname = 'vector'", Int::class.java) != 0 }
            val hasTable = {
                jdbc.queryForObject(
                    "select to_regclass(?) is not null",
                    Boolean::class.java,
                    "public.${PgVectorTitleEmbeddingStore.TABLE}",
                ) ==
                    true
            }
            when {
                product != "PostgreSQL" -> EmbeddingClusteringOffReasonView.NOT_POSTGRESQL
                !hasVector() -> EmbeddingClusteringOffReasonView.VECTOR_EXTENSION_MISSING
                !hasTable() -> EmbeddingClusteringOffReasonView.EMBEDDING_TABLE_MISSING
                else -> null
            }
        } catch (e: DataAccessException) {
            log.warn("cluster-v2 database check failed: {}", e.javaClass.simpleName)
            DATABASE_CHECK_FAILED
        }
}
