package com.traid.news.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.EventCluster
import com.traid.news.command.domain.repository.EventClusterRepository
import com.traid.news.command.domain.service.ClusterArticlesPolicyService
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterAssignment
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.OpenCluster
import com.traid.news.command.domain.vo.SourceType
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

private const val IN_CHUNK = 500

private fun ClusterTarget.symbolKey() = symbol?.value ?: MARKET_WIDE

private fun placeholders(n: Int) = List(n) { "?" }.joinToString(",")

/** 넣기만 한다(ADR-0021 6절). */
class JdbcEventClusterRepository(
    private val jdbc: JdbcTemplate,
    transactions: PlatformTransactionManager,
) : EventClusterRepository {
    private val tx = TransactionTemplate(transactions)

    override fun unclustered(
        since: Instant,
        limit: Int,
        algorithmVersion: String,
    ): List<Pair<ClusterArticle, List<ClusterTarget>>> {
        val sources = SourceType.entries.filter { it != SourceType.NAVER_NEWS }.map { it.name }
        val rows =
            jdbc.query(
                """select a.id, a.source_type, a.kind, a.language, a.title, a.summary, a.url, a.published_at, a.market
                   from article a
                   where a.published_at > ? and a.source_type in (${placeholders(sources.size)})
                     and not exists (select 1 from event_cluster_member m where m.article_id = a.id and m.algorithm_version = ?)
                   order by a.published_at, a.id
                   limit ?""",
                { rs, _ -> articleOf(rs) to rs.getString("market")?.let { runCatching { Market.valueOf(it) }.getOrNull() } },
                Timestamp.from(since),
                *sources.toTypedArray(),
                algorithmVersion,
                limit,
            )
        if (rows.isEmpty()) return emptyList()
        val symbols = symbolsOf(rows.map { it.first.id })
        return rows.map { (a, market) -> a to ClusterArticlesPolicyService.targetsOf(symbols[a.id].orEmpty(), market) }
    }

    override fun openClusters(
        target: ClusterTarget,
        kind: ArticleKind,
        lastAfter: Instant,
        algorithmVersion: String,
    ): List<OpenCluster> {
        val clusters =
            jdbc.query(
                """select c.id, c.first_article_id, c.first_published_at, c.algorithm_version, c.created_at
                   from event_cluster c
                   where c.symbol = ? and c.market = ? and c.kind = ? and c.algorithm_version = ?
                     and exists (select 1 from event_cluster_member m join article a on a.id = m.article_id
                                 where m.cluster_id = c.id and a.published_at >= ?)""",
                { rs, _ ->
                    EventCluster(
                        rs.getObject("id", UUID::class.java),
                        target,
                        kind,
                        rs.getObject("first_article_id", UUID::class.java),
                        rs.getTimestamp("first_published_at").toInstant(),
                        rs.getString("algorithm_version"),
                        rs.getTimestamp("created_at").toInstant(),
                    )
                },
                target.symbolKey(),
                target.market.name,
                kind.name,
                algorithmVersion,
                Timestamp.from(lastAfter),
            )
        if (clusters.isEmpty()) return emptyList()
        val members =
            jdbc
                .query(
                    """select m.cluster_id, a.id, a.source_type, a.kind, a.language, a.title, a.summary, a.url, a.published_at
                       from event_cluster_member m join article a on a.id = m.article_id
                       where m.cluster_id in (${placeholders(clusters.size)}) and m.symbol = ? and m.market = ?
                       order by a.published_at desc, a.id""",
                    { rs, _ -> rs.getObject("cluster_id", UUID::class.java) to articleOf(rs) },
                    *clusters.map { it.id }.toTypedArray(),
                    target.symbolKey(),
                    target.market.name,
                ).groupBy({ it.first }, { it.second })
        return clusters.mapNotNull { c ->
            val list = members[c.id].orEmpty()
            if (list.isEmpty()) {
                null
            } else {
                OpenCluster(c, list.take(ClusterArticlesPolicyService.RECENT_MEMBERS), list.maxOf { it.publishedAt })
            }
        }
    }

    override fun clustersOf(
        articleIds: Collection<UUID>,
        target: ClusterTarget,
        algorithmVersion: String,
    ): Map<UUID, UUID> =
        articleIds
            .distinct()
            .chunked(IN_CHUNK)
            .flatMap { chunk ->
                jdbc.query(
                    """select article_id, cluster_id from event_cluster_member
                       where article_id in (${placeholders(chunk.size)}) and symbol = ? and market = ? and algorithm_version = ?""",
                    { rs, _ -> rs.getObject("article_id", UUID::class.java) to rs.getObject("cluster_id", UUID::class.java) },
                    *chunk.toTypedArray(),
                    target.symbolKey(),
                    target.market.name,
                    algorithmVersion,
                )
            }.toMap()

    override fun save(assignments: List<ClusterAssignment>) {
        if (assignments.isEmpty()) return
        try {
            tx.executeWithoutResult {
                for (a in assignments) {
                    a.cluster?.let { c ->
                        jdbc.update(
                            """insert into event_cluster (id, market, symbol, kind, first_article_id, first_published_at, algorithm_version, created_at)
                               values (?, ?, ?, ?, ?, ?, ?, ?)""",
                            c.id,
                            c.target.market.name,
                            c.target.symbolKey(),
                            c.kind.name,
                            c.firstArticleId,
                            Timestamp.from(c.firstPublishedAt),
                            c.algorithmVersion,
                            Timestamp.from(c.createdAt),
                        )
                    }
                    val m = a.member
                    jdbc.update(
                        """insert into event_cluster_member (cluster_id, article_id, symbol, market, algorithm_version, role, similarity,
                               matched_article_id, joined_at)
                           values (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        m.clusterId,
                        m.articleId,
                        m.target.symbolKey(),
                        m.target.market.name,
                        m.algorithmVersion,
                        m.role.name,
                        m.similarity?.let { java.math.BigDecimal(it).setScale(5, java.math.RoundingMode.HALF_UP) },
                        m.matchedArticleId,
                        Timestamp.from(m.joinedAt),
                    )
                }
            }
        } catch (_: DuplicateKeyException) {
        }
    }

    private fun symbolsOf(ids: List<UUID>): Map<UUID, Set<Symbol>> =
        ids
            .chunked(IN_CHUNK)
            .flatMap { chunk ->
                jdbc.query(
                    "select article_id, symbol from article_symbol where article_id in (${placeholders(chunk.size)})",
                    { rs, _ -> rs.getObject(1, UUID::class.java) to runCatching { Symbol(rs.getString(2)) }.getOrNull() },
                    *chunk.toTypedArray(),
                )
            }.filter { it.second != null }
            .groupBy({ it.first }, { it.second!! })
            .mapValues { it.value.toSet() }

    private fun articleOf(rs: ResultSet) =
        ClusterArticle(
            id = rs.getObject("id", UUID::class.java),
            sourceType = SourceType.valueOf(rs.getString("source_type")),
            kind = runCatching { ArticleKind.valueOf(rs.getString("kind")) }.getOrDefault(ArticleKind.NEWS),
            language = if (rs.getString("language").equals("EN", ignoreCase = true)) Language.EN else Language.KO,
            title = rs.getString("title"),
            summary = rs.getString("summary") ?: "",
            url = rs.getString("url") ?: "",
            publishedAt = rs.getTimestamp("published_at").toInstant(),
        )
}

private const val MARKET_WIDE = ""
