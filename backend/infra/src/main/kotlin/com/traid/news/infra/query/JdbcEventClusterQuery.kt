package com.traid.news.infra.query

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.service.ClusterArticlesPolicyService
import com.traid.news.query.ClusterKindView
import com.traid.news.query.ClusterMembershipView
import com.traid.news.query.ClusterRoleView
import com.traid.news.query.ClusterStatsView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

private const val MARKET_WIDE = ""

private const val IN_CHUNK = 500

private fun symbolOf(raw: String): Symbol? = if (raw == MARKET_WIDE) null else Symbol(raw)

private fun placeholders(n: Int) = List(n) { "?" }.joinToString(",")

/** 매매 의견과 화면은 cluster-v1만 읽는다. cluster-v2(ADR-0030)는 1단계(그림자)에서 같은 표에 따로 쌓인다. */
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
            jdbc.query(
                "$clusterSelect where c.id in (${placeholders(chunk.size)}) and c.algorithm_version = ?",
                clusterRow,
                *chunk.toTypedArray(),
                ClusterArticlesPolicyService.ALGORITHM_VERSION,
            )
        }

    override fun membershipsOf(articleIds: Collection<UUID>): List<ClusterMembershipView> =
        articleIds.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            jdbc.query(
                "$memberSelect where article_id in (${placeholders(chunk.size)}) and algorithm_version = ?",
                memberRow,
                *chunk.toTypedArray(),
                ClusterArticlesPolicyService.ALGORITHM_VERSION,
            )
        }

    override fun members(clusterId: UUID): List<ClusterMembershipView> =
        jdbc.query(
            "$memberSelect where cluster_id = ? and algorithm_version = ? order by joined_at, article_id",
            memberRow,
            clusterId,
            ClusterArticlesPolicyService.ALGORITHM_VERSION,
        )

    override fun openedSince(
        since: Instant,
        kind: ClusterKindView?,
        marketWide: Boolean?,
    ): List<EventClusterView> {
        val where = mutableListOf("c.algorithm_version = ?", "c.first_published_at >= ?")
        val args = mutableListOf<Any>(ClusterArticlesPolicyService.ALGORITHM_VERSION, Timestamp.from(since))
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
            "$clusterSelect where c.algorithm_version = ? and c.symbol = ? and c.market = ? and c.first_published_at >= ? " +
                "order by c.first_published_at desc, c.id limit ?",
            clusterRow,
            ClusterArticlesPolicyService.ALGORITHM_VERSION,
            symbol.value,
            market.name,
            Timestamp.from(since),
            limit,
        )

    override fun stats(since: Instant): ClusterStatsView {
        val sizes =
            jdbc.query(
                """select (select count(*) from event_cluster_member m where m.cluster_id = c.id) as n
                   from event_cluster c where c.algorithm_version = ? and c.first_published_at >= ?""",
                { rs, _ -> rs.getInt(1) },
                ClusterArticlesPolicyService.ALGORITHM_VERSION,
                Timestamp.from(since),
            )
        val (repeats, ambiguous) =
            jdbc
                .query(
                    """select
                         coalesce(sum(case when m.role = 'REPEAT' then 1 else 0 end), 0),
                         coalesce(sum(case when m.role = 'REPEAT' and m.similarity >= ? and m.similarity < ? then 1 else 0 end), 0)
                       from event_cluster_member m join event_cluster c on c.id = m.cluster_id
                       where c.algorithm_version = ? and c.first_published_at >= ?""",
                    { rs, _ -> rs.getInt(1) to rs.getInt(2) },
                    ClusterArticlesPolicyService.AMBIGUOUS_SIMILARITY,
                    ClusterArticlesPolicyService.JOIN_SIMILARITY,
                    ClusterArticlesPolicyService.ALGORITHM_VERSION,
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
