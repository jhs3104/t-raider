package com.traid.news.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.application.ClusterArticlesByEmbeddingUseCase
import com.traid.news.command.application.ClusterReport
import com.traid.news.command.domain.repository.EventClusterRepository
import com.traid.news.command.domain.service.EmbeddingClusterPolicyService
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.support.http.HttpClients
import com.traid.support.ollama.LocalLlmGate
import com.traid.support.ollama.OllamaEmbedding
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals

/** 200이어도 임베딩이 비었거나 모자라거나 차원이 다르면 그 기사들은 cluster-v2로 묶이지 않고 DB에도 쓰지 않는다. Docker 없이 돈다. */
class TitleEmbeddingBadResponseTest {
    private lateinit var server: MockWebServer
    private val now = Instant.parse("2026-11-24T03:00:00Z")
    private val samsung = ClusterTarget(Market.KR, Symbol("005930"))

    @BeforeEach
    fun start() {
        server = MockWebServer().apply { start() }
    }

    @AfterEach
    fun stop() {
        server.shutdown()
    }

    private fun article(n: Int) =
        ClusterArticle(
            UUID.fromString("00000000-0000-0000-0000-%012d".format(n)),
            SourceType.KIS_NEWS_KR,
            ArticleKind.NEWS,
            Language.KO,
            "제목 $n",
            "",
            "https://news.example/$n",
            now.minusSeconds(600L + n),
        )

    @Test
    fun badEmbeddingResponsesLeaveTheArticlesUnclustered() {
        val bodies =
            listOf(
                mapOf("model" to "bge-m3", "embeddings" to emptyList<List<Double>>()),
                mapOf("model" to "bge-m3", "embeddings" to listOf(List(OllamaEmbedding.DIMENSIONS) { 0.1 })),
                mapOf("model" to "bge-m3", "embeddings" to listOf(listOf(0.1, 0.2), listOf(0.3, 0.4))),
            )
        for (body in bodies) {
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(HttpClients.json.writeValueAsString(body)))
            val clusters = mockk<EventClusterRepository>(relaxed = true)
            every { clusters.unclustered(any(), any(), EmbeddingClusterPolicyService.ALGORITHM_VERSION) } returns
                listOf(article(1) to listOf(samsung), article(2) to listOf(samsung))
            val jdbc = mockk<JdbcTemplate>(relaxed = true)
            val store =
                PgVectorTitleEmbeddingStore(
                    jdbc,
                    OllamaEmbedding.model(server.url("/").toString(), "bge-m3", LocalLlmGate()),
                    "ollama:bge-m3",
                )

            val report =
                ClusterArticlesByEmbeddingUseCase(
                    clusters,
                    store,
                    { emptyMap() },
                    Clock.fixed(now, ZoneOffset.UTC),
                ).clusterPending()

            assertEquals(ClusterReport(2, 0, 0, 2), report, body.toString())
            verify(exactly = 0) { clusters.save(any()) }
            verify(exactly = 0) { jdbc.batchUpdate(any<String>(), any<org.springframework.jdbc.core.BatchPreparedStatementSetter>()) }
        }
    }
}
