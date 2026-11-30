package com.traid.news.infra.persistence

import com.traid.news.command.application.TitleEmbeddingEntry
import com.traid.news.command.application.TitleEmbeddingMatch
import com.traid.news.command.application.TitleEmbeddingStore
import com.traid.support.ollama.OllamaEmbedding
import org.springframework.ai.document.Document
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.vectorstore.SearchRequest
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder
import org.springframework.ai.vectorstore.pgvector.PgVectorStore
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.util.UUID

/**
 * ADR-0030 3절. 문서 하나 = (기사, 대상). 표와 인덱스는 Flyway가 만들고 PgVectorStore는 만들지 않는다.
 * 메타데이터는 JSON이라 형 검사가 약하다: publishedAt은 숫자(epoch 초)로 넣어야 필터가 숫자로 비교한다.
 */
class PgVectorTitleEmbeddingStore(
    jdbc: JdbcTemplate,
    embeddingModel: EmbeddingModel,
    private val modelId: String,
) : TitleEmbeddingStore {
    private val store =
        PgVectorStore
            .builder(jdbc, embeddingModel)
            .vectorTableName(TABLE)
            .dimensions(OllamaEmbedding.DIMENSIONS)
            .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
            .indexType(PgVectorStore.PgIndexType.HNSW)
            .initializeSchema(false)
            .build()

    override fun add(entries: List<TitleEmbeddingEntry>) {
        if (entries.isEmpty()) return
        store.add(
            entries.map {
                Document
                    .builder()
                    .id(documentId(it, modelId).toString())
                    .text(it.text)
                    .metadata(
                        mapOf(
                            "articleId" to it.articleId.toString(),
                            "market" to it.target.market.name,
                            "symbol" to symbolKey(it),
                            "kind" to it.kind.name,
                            "publishedAt" to it.publishedAt.epochSecond,
                            "model" to modelId,
                        ),
                    ).build()
            },
        )
    }

    override fun nearest(
        entry: TitleEmbeddingEntry,
        publishedSince: Instant,
        limit: Int,
    ): List<TitleEmbeddingMatch> {
        val b = FilterExpressionBuilder()
        val filter =
            b
                .and(
                    b.and(
                        b.and(b.eq("market", entry.target.market.name), b.eq("symbol", symbolKey(entry))),
                        b.and(b.eq("kind", entry.kind.name), b.eq("model", modelId)),
                    ),
                    b.gte("publishedAt", publishedSince.epochSecond),
                ).build()
        val request =
            SearchRequest
                .builder()
                .query(entry.text)
                .topK(limit)
                .similarityThresholdAll()
                .filterExpression(filter)
                .build()
        return store.similaritySearch(request).map {
            TitleEmbeddingMatch(UUID.fromString(it.metadata["articleId"] as String), it.score ?: 0.0)
        }
    }

    companion object {
        const val TABLE = "news_embedding"

        /** (기사, 대상, 모델)이 같으면 같은 ID라 다시 넣어도 줄이 늘지 않는다. */
        fun documentId(
            entry: TitleEmbeddingEntry,
            modelId: String,
        ): UUID =
            UUID.nameUUIDFromBytes(
                "${entry.articleId}|${entry.target.market.name}|${symbolKey(entry)}|$modelId".toByteArray(Charsets.UTF_8),
            )

        private fun symbolKey(entry: TitleEmbeddingEntry) = entry.target.symbol?.value ?: ""
    }
}
