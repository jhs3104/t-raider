package com.traid.news.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.EventCluster
import com.traid.news.command.domain.repository.EventClusterRepository
import com.traid.news.command.domain.service.ClusterArticlesPolicy
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterAssignment
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.OpenCluster
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.query.ClusterKindView
import com.traid.news.query.ClusterMembershipView
import com.traid.news.query.ClusterRoleView
import com.traid.news.query.ClusterStatsView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

private const val MARKET_WIDE = ""
private const val IN_CHUNK = 500

private fun ClusterTarget.symbolKey() = symbol?.value ?: MARKET_WIDE

private fun symbolOf(raw: String): Symbol? = if (raw == MARKET_WIDE) null else Symbol(raw)

private fun placeholders(n: Int) = List(n) { "?" }.joinToString(",")

/** 사건 묶음 표(news 컨텍스트 소유). 넣기만 한다(ADR-0021 6절). */
class JdbcEventClusterRepository(
    private val jdbc: JdbcTemplate,
    transactions: PlatformTransactionManager,
) : EventClusterRepository {
    private val tx = TransactionTemplate(transactions)

    override fun unclustered(
        since: Instant,
        limit: Int,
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
                ClusterArticlesPolicy.ALGORITHM_VERSION,
                limit,
            )
        if (rows.isEmpty()) return emptyList()
        val symbols = symbolsOf(rows.map { it.first.id })
        return rows.map { (a, market) -> a to ClusterArticlesPolicy.targetsOf(symbols[a.id].orEmpty(), market) }
    }

    override fun openClusters(
        target: ClusterTarget,
        kind: ArticleKind,
        lastAfter: Instant,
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
                ClusterArticlesPolicy.ALGORITHM_VERSION,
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
                OpenCluster(c, list.take(ClusterArticlesPolicy.RECENT_MEMBERS), list.maxOf { it.publishedAt })
            }
        }
    }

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
            // 다른 실행이 같은 기사를 먼저 묶었다. 넣은 것은 모두 되돌려졌고 그쪽 배정이 남는다.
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

/** 사건 묶음의 공개 조회 (news.query). */
class JdbcEventClusterQuery(
    private val jdbc: JdbcTemplate,
) : EventClusterQuery {
    private val clusterSelect =
        """select c.id, c.market, c.symbol, c.kind, c.first_article_id, c.first_published_at, c.algorithm_version, c.created_at,
                  a.backfill as first_backfill,
                  (select count(*) from event_cluster_member m where m.cluster_id = c.id) as article_count
           from event_cluster c join article a on a.id = c.first_article_id"""

    private val clusterRow =
        RowMapper { rs, _ ->
            EventClusterView(
                id = rs.getObject("id", UUID::class.java),
                market = Market.valueOf(rs.getString("market")),
                symbol = symbolOf(rs.getString("symbol")),
                kind = ClusterKindView.valueOf(rs.getString("kind")),
                firstArticleId = rs.getObject("first_article_id", UUID::class.java),
                firstPublishedAt = rs.getTimestamp("first_published_at").toInstant(),
                firstBackfill = rs.getBoolean("first_backfill"),
                algorithmVersion = rs.getString("algorithm_version"),
                createdAt = rs.getTimestamp("created_at").toInstant(),
                articleCount = rs.getInt("article_count"),
            )
        }

    private val memberRow =
        RowMapper { rs, _ ->
            ClusterMembershipView(
                clusterId = rs.getObject("cluster_id", UUID::class.java),
                articleId = rs.getObject("article_id", UUID::class.java),
                market = Market.valueOf(rs.getString("market")),
                symbol = symbolOf(rs.getString("symbol")),
                role = ClusterRoleView.valueOf(rs.getString("role")),
                similarity = rs.getBigDecimal("similarity")?.toDouble(),
                matchedArticleId = rs.getObject("matched_article_id", UUID::class.java),
                joinedAt = rs.getTimestamp("joined_at").toInstant(),
            )
        }

    private val memberSelect =
        "select cluster_id, article_id, market, symbol, role, similarity, matched_article_id, joined_at from event_cluster_member"

    override fun clusters(ids: Collection<UUID>): List<EventClusterView> =
        ids.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            jdbc.query("$clusterSelect where c.id in (${placeholders(chunk.size)})", clusterRow, *chunk.toTypedArray())
        }

    override fun membershipsOf(articleIds: Collection<UUID>): List<ClusterMembershipView> =
        articleIds.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            jdbc.query(
                "$memberSelect where article_id in (${placeholders(chunk.size)}) and algorithm_version = ?",
                memberRow,
                *chunk.toTypedArray(),
                ClusterArticlesPolicy.ALGORITHM_VERSION,
            )
        }

    override fun members(clusterId: UUID): List<ClusterMembershipView> =
        jdbc.query("$memberSelect where cluster_id = ? order by joined_at, article_id", memberRow, clusterId)

    override fun openedSince(
        since: Instant,
        kind: ClusterKindView?,
        marketWide: Boolean?,
    ): List<EventClusterView> {
        val where = mutableListOf("c.first_published_at >= ?")
        val args = mutableListOf<Any>(Timestamp.from(since))
        kind?.let {
            where += "c.kind = ?"
            args += it.name
        }
        when (marketWide) {
            true -> where += "c.symbol = ''"
            false -> where += "c.symbol <> ''"
            null -> Unit
        }
        return jdbc.query(
            "$clusterSelect where ${where.joinToString(" and ")} order by c.first_published_at, c.id",
            clusterRow,
            *args.toTypedArray(),
        )
    }

    override fun recentForSymbol(
        symbol: Symbol,
        market: Market,
        since: Instant,
        limit: Int,
    ): List<EventClusterView> =
        jdbc.query(
            "$clusterSelect where c.symbol = ? and c.market = ? and c.first_published_at >= ? order by c.first_published_at desc, c.id limit ?",
            clusterRow,
            symbol.value,
            market.name,
            Timestamp.from(since),
            limit,
        )

    override fun stats(since: Instant): ClusterStatsView {
        val sizes =
            jdbc.query(
                """select (select count(*) from event_cluster_member m where m.cluster_id = c.id) as n
                   from event_cluster c where c.first_published_at >= ?""",
                { rs, _ -> rs.getInt(1) },
                Timestamp.from(since),
            )
        val (repeats, ambiguous) =
            jdbc
                .query(
                    """select
                         coalesce(sum(case when m.role = 'REPEAT' then 1 else 0 end), 0),
                         coalesce(sum(case when m.role = 'REPEAT' and m.similarity >= ? and m.similarity < ? then 1 else 0 end), 0)
                       from event_cluster_member m join event_cluster c on c.id = m.cluster_id
                       where c.first_published_at >= ?""",
                    { rs, _ -> rs.getInt(1) to rs.getInt(2) },
                    ClusterArticlesPolicy.AMBIGUOUS_SIMILARITY,
                    ClusterArticlesPolicy.JOIN_SIMILARITY,
                    Timestamp.from(since),
                ).first()
        return ClusterStatsView(
            clusters = sizes.size,
            members = sizes.sum(),
            repeats = repeats,
            ambiguousJoins = ambiguous,
            sizeDistribution = sizes.groupingBy { it }.eachCount().toSortedMap(),
        )
    }
}
