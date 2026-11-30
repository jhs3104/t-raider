package com.traid.news.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.repository.EventClusterRepository
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.infra.config.EmbeddingClusteringProvider
import com.traid.news.query.EmbeddingClusteringOffReasonView
import com.traid.news.query.EmbeddingClusteringQuery
import com.traid.news.query.EventClusterQuery
import com.traid.support.DbTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.TestPropertySource
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * ADR-0030 1단계: 확장이 없는 embedded PostgreSQL에서도 마이그레이션이 통과하고 cluster-v2는 꺼진 채 앱이 뜬다.
 * cluster-v2 줄이 같은 표에 있어도 매매 의견과 화면이 읽는 조회와 cluster-v1 묶기는 cluster-v1만 본다.
 */
@TestPropertySource(properties = ["traid.ollama.base-url=http://127.0.0.1:9"])
class EmbeddingClusteringShadowDbTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var status: EmbeddingClusteringQuery

    @Autowired lateinit var provider: EmbeddingClusteringProvider

    @Autowired lateinit var clusters: EventClusterRepository

    @Autowired lateinit var query: EventClusterQuery

    private val t0 = Instant.parse("2026-11-24T00:00:00Z")
    private val created = mutableListOf<UUID>()

    /** 다른 DbTest가 같은 embedded DB에서 article을 지운다. */
    @AfterEach
    fun cleanUp() {
        jdbc.update("delete from event_cluster_member where symbol = '777777'")
        jdbc.update("delete from event_cluster where symbol = '777777'")
        jdbc.update("delete from article_symbol where symbol = '777777'")
        created.forEach { jdbc.update("delete from article where id = ?", it) }
        created.clear()
    }

    @Test
    fun withoutPgvectorTheMigrationPassesAndClusterV2IsOffWithAReason() {
        assertEquals(0, jdbc.queryForObject("select count(*) from pg_extension where extname = 'vector'", Int::class.java))
        assertNull(jdbc.queryForObject("select to_regclass('public.news_embedding')::text", String::class.java))
        assertEquals(
            1,
            jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '39' and script like '%news_embedding%' and success",
                Int::class.java,
            ),
        )
        val s = status.status()
        assertFalse(s.enabled)
        assertEquals(EmbeddingClusteringOffReasonView.VECTOR_EXTENSION_MISSING, s.offReason)
        assertEquals("cluster-v2", s.algorithmVersion)
        assertEquals("ollama:bge-m3", s.modelId)
        assertNull(provider.useCase())
    }

    private fun article(at: Instant): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """insert into article (id, source_type, external_key, kind, title, summary, url, published_at, collected_at, market, language,
                   backfill, target_priority)
               values (?, 'KIS_NEWS_KR', ?, 'NEWS', '제목', '', ?, ?, ?, 'KR', 'KO', false, 'HOLDING')""",
            id,
            "k-$id",
            "https://news.example/$id",
            Timestamp.from(at),
            Timestamp.from(at),
        )
        jdbc.update("insert into article_symbol (article_id, symbol) values (?, '777777')", id)
        created += id
        return id
    }

    private fun cluster(
        article: UUID,
        at: Instant,
        version: String,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """insert into event_cluster (id, market, symbol, kind, first_article_id, first_published_at, algorithm_version, created_at)
               values (?, 'KR', '777777', 'NEWS', ?, ?, ?, ?)""",
            id,
            article,
            Timestamp.from(at),
            version,
            Timestamp.from(at),
        )
        jdbc.update(
            """insert into event_cluster_member (cluster_id, article_id, symbol, market, algorithm_version, role, joined_at)
               values (?, ?, '777777', 'KR', ?, 'NEW', ?)""",
            id,
            article,
            version,
            Timestamp.from(at),
        )
        return id
    }

    @Test
    fun clusterV2RowsAreInvisibleToClusterV1AndToTheQueriesOpinionsRead() {
        val onlyV2 = article(t0)
        val both = article(t0.plusSeconds(60))
        val v2Cluster = cluster(onlyV2, t0, "cluster-v2")
        val v1Cluster = cluster(both, t0.plusSeconds(60), "cluster-v1")
        cluster(both, t0.plusSeconds(60), "cluster-v2")
        val target = ClusterTarget(Market.KR, Symbol("777777"))

        val pendingV1 = clusters.unclustered(t0.minusSeconds(3600), 500, "cluster-v1").map { it.first.id }
        assertEquals(listOf(onlyV2), pendingV1.filter { it == onlyV2 || it == both })
        val pendingV2 = clusters.unclustered(t0.minusSeconds(3600), 500, "cluster-v2").map { it.first.id }
        assertFalse(onlyV2 in pendingV2 || both in pendingV2)
        assertEquals(
            listOf(v1Cluster),
            clusters.openClusters(target, ArticleKind.NEWS, t0.minusSeconds(3600), "cluster-v1").map { it.cluster.id },
        )
        assertEquals(mapOf(both to v1Cluster), clusters.clustersOf(listOf(onlyV2, both), target, "cluster-v1"))

        assertEquals(listOf(v1Cluster), query.recentForSymbol(Symbol("777777"), Market.KR, t0.minusSeconds(3600), 10).map { it.id })
        assertEquals(
            listOf(v1Cluster),
            query.openedSince(t0.minusSeconds(1), null, false).filter { it.symbol == Symbol("777777") }.map { it.id },
        )
        assertEquals(listOf(v1Cluster), query.clusters(listOf(v1Cluster, v2Cluster)).map { it.id })
        assertEquals(listOf(both to v1Cluster), query.membershipsOf(listOf(onlyV2, both)).map { it.articleId to it.clusterId })
        assertEquals(emptyList(), query.members(v2Cluster))
    }
}
