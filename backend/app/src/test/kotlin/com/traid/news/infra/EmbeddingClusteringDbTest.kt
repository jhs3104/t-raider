package com.traid.news.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.infra.config.EmbeddingClusteringProvider
import com.traid.news.query.ClusterRoleView
import com.traid.news.query.EmbeddingClusteringOffReasonView
import com.traid.news.query.EmbeddingClusteringQuery
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.PriorClusterView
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
 * ADR-0030 5절: 확장이 없는 embedded PostgreSQL에서도 마이그레이션이 통과하고 cluster-v2는 꺼진 채 앱이 뜬다.
 * ADR-0031 2·3절: 새 묶음을 찾는 조회는 cluster-v2만, ID로 찾는 조회는 cluster-v1도 읽는다.
 */
@TestPropertySource(properties = ["traid.ollama.base-url=http://127.0.0.1:9"])
class EmbeddingClusteringDbTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var status: EmbeddingClusteringQuery

    @Autowired lateinit var provider: EmbeddingClusteringProvider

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
        member(id, article, at, version, "NEW", null)
        return id
    }

    private fun member(
        cluster: UUID,
        article: UUID,
        at: Instant,
        version: String,
        role: String,
        similarity: Double?,
    ) {
        jdbc.update(
            """insert into event_cluster_member (cluster_id, article_id, symbol, market, algorithm_version, role, similarity, joined_at)
               values (?, ?, '777777', 'KR', ?, ?, ?, ?)""",
            cluster,
            article,
            version,
            role,
            similarity,
            Timestamp.from(at),
        )
    }

    @Test
    fun queriesForNewClustersReadClusterV2OnlyAndQueriesByIdReadEveryVersion() {
        val onlyV1 = article(t0)
        val onlyV2 = article(t0.plusSeconds(60))
        val v1Cluster = cluster(onlyV1, t0, "cluster-v1")
        val v2Cluster = cluster(onlyV2, t0.plusSeconds(60), "cluster-v2")

        assertEquals(listOf(v2Cluster), query.recentForSymbol(Symbol("777777"), Market.KR, t0.minusSeconds(3600), 10).map { it.id })
        assertEquals(
            listOf(v2Cluster),
            query.openedSince(t0.minusSeconds(1), null, false).filter { it.symbol == Symbol("777777") }.map { it.id },
        )

        assertEquals(setOf(v1Cluster, v2Cluster), query.clusters(listOf(v1Cluster, v2Cluster)).map { it.id }.toSet())
        assertEquals(listOf(onlyV1), query.members(v1Cluster).map { it.articleId })
        assertEquals(listOf(onlyV2), query.members(v2Cluster).map { it.articleId })
    }

    @Test
    fun aClusterV2ClusterCarriesTheClusterV1ClusterItsFirstArticleWasIn() {
        val handled = article(t0)
        val repeat = article(t0.plusSeconds(30))
        val fresh = article(t0.plusSeconds(60))
        val v1Cluster = cluster(handled, t0, "cluster-v1")
        member(v1Cluster, repeat, t0.plusSeconds(30), "cluster-v1", "REPEAT", 0.6)
        val fromV1New = cluster(handled, t0, "cluster-v2")
        val fromV1Repeat = cluster(repeat, t0.plusSeconds(30), "cluster-v2")
        val v2Only = cluster(fresh, t0.plusSeconds(60), "cluster-v2")

        val prior =
            query
                .openedSince(t0.minusSeconds(1), null, false)
                .filter { it.symbol == Symbol("777777") }
                .associate { it.id to it.priorCluster }
        assertEquals(
            mapOf(
                fromV1New to PriorClusterView(v1Cluster, firstArticleWasRepeat = false),
                fromV1Repeat to PriorClusterView(v1Cluster, firstArticleWasRepeat = true),
                v2Only to null,
            ),
            prior,
        )
        assertNull(query.clusters(listOf(v1Cluster)).single().priorCluster)
    }

    @Test
    fun membershipsFallBackToClusterV1OnlyWhereTheArticleHasNoClusterV2Row() {
        val both = article(t0)
        val onlyV1 = article(t0.plusSeconds(30))
        val v1Cluster = cluster(both, t0, "cluster-v1")
        member(v1Cluster, onlyV1, t0.plusSeconds(30), "cluster-v1", "REPEAT", 0.6)
        val v2Cluster = cluster(both, t0, "cluster-v2")

        val rows = query.membershipsOf(listOf(both, onlyV1)).associate { it.articleId to (it.clusterId to it.role) }
        assertEquals(
            mapOf(both to (v2Cluster to ClusterRoleView.NEW), onlyV1 to (v1Cluster to ClusterRoleView.REPEAT)),
            rows,
        )
    }

    @Test
    fun statsCountClusterV2OnlyWithTheClusterV2AmbiguousBand() {
        val before = query.stats(t0.minusSeconds(1))
        val v1First = article(t0)
        val v1Cluster = cluster(v1First, t0, "cluster-v1")
        member(v1Cluster, article(t0.plusSeconds(10)), t0.plusSeconds(10), "cluster-v1", "REPEAT", 0.4)
        val v2First = article(t0.plusSeconds(20))
        val v2Cluster = cluster(v2First, t0.plusSeconds(20), "cluster-v2")
        member(v2Cluster, article(t0.plusSeconds(30)), t0.plusSeconds(30), "cluster-v2", "REPEAT", 0.8)
        member(v2Cluster, article(t0.plusSeconds(40)), t0.plusSeconds(40), "cluster-v2", "REPEAT", 0.9)

        val after = query.stats(t0.minusSeconds(1))
        assertEquals(before.clusters + 1, after.clusters)
        assertEquals(before.members + 3, after.members)
        assertEquals(before.repeats + 2, after.repeats)
        assertEquals(before.ambiguousJoins + 1, after.ambiguousJoins)
    }
}
