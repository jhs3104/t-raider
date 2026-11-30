package com.traid.news.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.application.ClusterArticlesByEmbeddingUseCase
import com.traid.news.command.application.ClusterArticlesUseCase
import com.traid.news.command.application.ClusterReport
import com.traid.news.command.application.TitleEmbeddingEntry
import com.traid.news.command.domain.service.EmbeddingClusterPolicyService
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.support.http.HttpClients
import com.traid.support.ollama.LocalLlmGate
import com.traid.support.ollama.OllamaEmbedding
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ADR-0030 3·5절: pgvector가 든 PostgreSQL(맥미니와 같은 판)에서 마이그레이션, PgVectorStore의 넣기와 필터 검색, cluster-v2 묶기를 확인한다.
 * Docker가 없는 기계에서는 건너뛴다. 임베딩은 MockWebServer가 정해진 벡터로 돌려준다(실제 Ollama를 부르지 않는다).
 */
@Testcontainers(disabledWithoutDocker = true)
class PgVectorTitleEmbeddingStoreTest {
    companion object {
        @Container
        @JvmStatic
        val pg: PostgreSQLContainer =
            PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"))

        lateinit var jdbc: JdbcTemplate
        lateinit var dataSource: DriverManagerDataSource

        @BeforeAll
        @JvmStatic
        fun migrate() {
            dataSource = DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password)
            Flyway
                .configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration", "classpath:db/vendor/postgresql")
                .load()
                .migrate()
            jdbc = JdbcTemplate(dataSource)
        }

        const val DIM = 1024

        fun unit(vararg parts: Pair<Int, Double>): List<Double> {
            val v = MutableList(DIM) { 0.0 }
            parts.forEach { (i, x) -> v[i] = x }
            val norm = sqrt(v.sumOf { it * it })
            return v.map { it / norm }
        }
    }

    private val t0 = Instant.parse("2026-11-24T00:00:00Z")
    private val samsung = ClusterTarget(Market.KR, Symbol("005930"))
    private val hynix = ClusterTarget(Market.KR, Symbol("000660"))
    private val krWide = ClusterTarget(Market.KR, null)
    private lateinit var server: MockWebServer
    private val vectors = ConcurrentHashMap<String, List<Double>>()
    private val failing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @BeforeEach
    fun setUp() {
        jdbc.execute("truncate news_embedding, event_cluster_member, event_cluster, article_symbol, article cascade")
        server = MockWebServer()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val input =
                        HttpClients.json
                            .readTree(request.body.readUtf8())
                            .get("input")
                            .values()
                            .map { it.asString() }
                    if (input.any { it in failing }) return MockResponse().setResponseCode(500).setBody("boom")
                    val out = input.map { vectors[it] ?: unit((it.hashCode() and 0x3ff) to 1.0, 1023 to 0.01) }
                    return MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody(HttpClients.json.writeValueAsString(mapOf("model" to "bge-m3", "embeddings" to out)))
                }
            }
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun store() =
        PgVectorTitleEmbeddingStore(
            jdbc,
            OllamaEmbedding.model(server.url("/").toString(), "bge-m3", LocalLlmGate()),
            "ollama:bge-m3",
        )

    private fun entry(
        target: ClusterTarget,
        text: String,
        at: Instant,
        kind: ArticleKind = ArticleKind.NEWS,
        id: UUID = UUID.randomUUID(),
    ) = TitleEmbeddingEntry(id, target, kind, at, text)

    @Test
    fun theMigrationCreatesTheTableShapePgVectorStoreExpects() {
        val columns =
            jdbc.queryForList(
                """select a.attname as name, format_type(a.atttypid, a.atttypmod) as type
                   from pg_attribute a where a.attrelid = 'news_embedding'::regclass and a.attnum > 0 and not a.attisdropped
                   order by a.attnum""",
            )
        assertEquals(
            listOf("id" to "uuid", "content" to "text", "metadata" to "json", "embedding" to "vector(1024)"),
            columns.map { it["name"] to it["type"] },
        )
        val index = jdbc.queryForObject("select indexdef from pg_indexes where indexname = 'news_embedding_index'", String::class.java)!!
        assertTrue(index.contains("USING hnsw (embedding vector_cosine_ops)"), index)
        assertEquals(1, jdbc.queryForObject("select count(*) from pg_extension where extname = 'vector'", Int::class.java))
    }

    @Test
    fun addingTheSameArticleAndTargetAgainKeepsOneRowWithItsMetadata() {
        val e = entry(samsung, "4분기 영업이익 10조", t0)
        store().add(listOf(e))
        store().add(listOf(e))

        val rows = jdbc.queryForList("select id, content, metadata::text as metadata from news_embedding")
        assertEquals(1, rows.size)
        assertEquals("4분기 영업이익 10조", rows.single()["content"])
        val meta = HttpClients.json.readTree(rows.single()["metadata"] as String)
        assertEquals(e.articleId.toString(), meta.get("articleId").asString())
        assertEquals("KR", meta.get("market").asString())
        assertEquals("005930", meta.get("symbol").asString())
        assertEquals("NEWS", meta.get("kind").asString())
        assertTrue(meta.get("publishedAt").isNumber)
        assertEquals(t0.epochSecond, meta.get("publishedAt").asLong())
        assertEquals("ollama:bge-m3", meta.get("model").asString())
        assertEquals(PgVectorTitleEmbeddingStore.documentId(e, "ollama:bge-m3"), rows.single()["id"])
    }

    @Test
    fun searchKeepsOnlyTheSameTargetKindModelAndPublishedSinceComparedAsNumbers() {
        vectors["질의"] = unit(0 to 1.0)
        vectors["같은 종목"] = unit(0 to 0.9, 1 to 0.4)
        vectors["같은 종목 오래됨"] = unit(0 to 1.0)
        vectors["다른 종목"] = unit(0 to 1.0)
        vectors["시장 전체"] = unit(0 to 1.0)
        vectors["공시"] = unit(0 to 1.0)
        val same = entry(samsung, "같은 종목", t0.minus(Duration.ofHours(47)))
        // 문자열로 비교하면 "999..."가 "1764..."보다 커서 걸러지지 않는다. 자릿수가 다른 epoch 초로 숫자 비교를 확인한다.
        val old = entry(samsung, "같은 종목 오래됨", Instant.ofEpochSecond(999_999_999))
        val s = store()
        s.add(
            listOf(
                same,
                old,
                entry(hynix, "다른 종목", t0),
                entry(krWide, "시장 전체", t0),
                entry(samsung, "공시", t0, kind = ArticleKind.DISCLOSURE),
            ),
        )
        jdbc.update(
            "insert into news_embedding (id, content, metadata, embedding) select gen_random_uuid(), content, " +
                "jsonb_set(metadata::jsonb, '{model}', '\"ollama:other\"')::json, embedding from news_embedding where content = '같은 종목'",
        )

        val found = s.nearest(entry(samsung, "질의", t0), t0.minus(Duration.ofHours(48)), 20)

        assertEquals(listOf(same.articleId), found.map { it.articleId })
        assertEquals(0.9 / sqrt(0.97), found.single().similarity, 1e-4)

        val wide = s.nearest(entry(krWide, "질의", t0), t0.minus(Duration.ofHours(12)), 20)
        assertEquals(1, wide.size)
    }

    @Test
    fun theFilterStillFindsTheTargetWhenManyCloserRowsBelongToOtherTargets() {
        vectors["질의"] = unit(0 to 1.0)
        vectors["삼성 기사"] = unit(0 to 0.8, 1 to 0.6)
        val mine = entry(samsung, "삼성 기사", t0)
        val s = store()
        s.add(listOf(mine))
        val query = unit(0 to 1.0).joinToString(",", "[", "]")
        jdbc.update(
            """insert into news_embedding (id, content, metadata, embedding)
               select gen_random_uuid(), 'other',
                      json_build_object('articleId', gen_random_uuid()::text, 'market', 'KR', 'symbol', lpad(g::text, 6, '0'),
                                        'kind', 'NEWS', 'publishedAt', ?::bigint, 'model', 'ollama:bge-m3'),
                      ?::vector
               from generate_series(1, 3000) g""",
            t0.epochSecond,
            query,
        )
        jdbc.execute("analyze news_embedding")

        val found = s.nearest(entry(samsung, "질의", t0), t0.minus(Duration.ofHours(48)), 20)

        assertEquals(listOf(mine.articleId), found.map { it.articleId })
    }

    private fun article(
        title: String,
        at: Instant,
        symbol: String? = "005930",
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """insert into article (id, source_type, external_key, kind, title, summary, url, published_at, collected_at, market, language,
                   backfill, target_priority)
               values (?, 'KIS_NEWS_KR', ?, 'NEWS', ?, '', ?, ?, ?, 'KR', 'KO', false, 'HOLDING')""",
            id,
            "k-$id",
            title,
            "https://news.example/$id",
            Timestamp.from(at),
            Timestamp.from(at),
        )
        symbol?.let { jdbc.update("insert into article_symbol (article_id, symbol) values (?, ?)", id, it) }
        return id
    }

    private fun memberships(version: String) =
        jdbc
            .queryForList(
                "select article_id, cluster_id, role, similarity, matched_article_id from event_cluster_member where algorithm_version = ?",
                version,
            ).associateBy { it["article_id"] as UUID }

    @Test
    fun clusterV2JoinsDifferentWordingsOfOneEventNextToClusterV1AndRetriesAFailedArticle() {
        val now = t0.plus(Duration.ofHours(3))
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        vectors["실적 서프라이즈"] = unit(0 to 1.0)
        vectors["삼전 4분기 영업익 10조"] = unit(0 to 0.9, 1 to sqrt(0.19))
        vectors["반도체 수출 급증"] = unit(2 to 1.0)
        val first = article("삼성전자 실적 서프라이즈", t0)
        val second = article("삼전 4분기 영업익 10조", t0.plus(Duration.ofHours(1)))
        val third = article("반도체 수출 급증", t0.plus(Duration.ofHours(2)))
        failing += "반도체 수출 급증"
        val repo = JdbcEventClusterRepository(jdbc, DataSourceTransactionManager(dataSource))
        val names = { mapOf(Symbol("005930") to "삼성전자") }
        val v2 = ClusterArticlesByEmbeddingUseCase(repo, store(), names, clock)

        ClusterArticlesUseCase(repo, names, clock).clusterPending()
        val firstRun = v2.clusterPending()

        assertEquals(ClusterReport(3, 0, 0, 3), firstRun)
        assertTrue(memberships(EmbeddingClusterPolicyService.ALGORITHM_VERSION).isEmpty())

        // 넣기는 되고 한 기사의 검색만 실패하는 순환
        failing.clear()
        val secondRun = ClusterArticlesByEmbeddingUseCase(repo, SearchFailingStore(store(), "반도체 수출 급증"), names, clock).clusterPending()

        assertEquals(ClusterReport(3, 1, 1, 1), secondRun)
        val v2Members = memberships(EmbeddingClusterPolicyService.ALGORITHM_VERSION)
        assertEquals(setOf(first, second), v2Members.keys)
        assertEquals("NEW", v2Members.getValue(first)["role"])
        assertEquals("REPEAT", v2Members.getValue(second)["role"])
        assertEquals(first, v2Members.getValue(second)["matched_article_id"])
        assertEquals(v2Members.getValue(first)["cluster_id"], v2Members.getValue(second)["cluster_id"])
        assertEquals(0.9, (v2Members.getValue(second)["similarity"] as java.math.BigDecimal).toDouble(), 1e-4)

        val thirdRun = v2.clusterPending()
        assertEquals(ClusterReport(1, 1, 0, 0), thirdRun)
        assertEquals(setOf(first, second, third), memberships(EmbeddingClusterPolicyService.ALGORITHM_VERSION).keys)

        // cluster-v1은 글자가 겹치지 않는 두 제목을 따로 묶고, v2 실행에 영향받지 않는다.
        val v1Members = memberships("cluster-v1")
        assertEquals(setOf(first, second, third), v1Members.keys)
        assertTrue(v1Members.values.all { it["role"] == "NEW" })
        assertEquals(3, jdbc.queryForObject("select count(*) from event_cluster where algorithm_version = 'cluster-v1'", Int::class.java))
    }

    private class SearchFailingStore(
        private val delegate: PgVectorTitleEmbeddingStore,
        private val failText: String,
    ) : com.traid.news.command.application.TitleEmbeddingStore by delegate {
        override fun nearest(
            entry: TitleEmbeddingEntry,
            publishedSince: Instant,
            limit: Int,
        ) = if (entry.text == failText) error("search failed") else delegate.nearest(entry, publishedSince, limit)
    }
}
