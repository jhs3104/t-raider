package com.traid.news.query

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.util.UUID

/** ADR-0021 6절: 묶음을 연 (기사, 대상)은 NEW, 이미 있던 묶음에 든 것은 REPEAT다. */
enum class ClusterRoleView { NEW, REPEAT }

enum class ClusterKindView { NEWS, DISCLOSURE }

data class EventClusterView(
    val id: UUID,
    val market: Market,
    val symbol: Symbol?,
    val kind: ClusterKindView,
    val firstArticleId: UUID,
    val firstPublishedAt: Instant,
    val firstBackfill: Boolean,
    val algorithmVersion: String,
    val createdAt: Instant,
    val articleCount: Int,
)

data class ClusterMembershipView(
    val clusterId: UUID,
    val articleId: UUID,
    val market: Market,
    val symbol: Symbol?,
    val role: ClusterRoleView,
    val similarity: Double?,
    val matchedArticleId: UUID?,
    val joinedAt: Instant,
)

data class ClusterStatsView(
    val clusters: Int,
    val members: Int,
    val repeats: Int,
    val ambiguousJoins: Int,
    val sizeDistribution: Map<Int, Int>,
)

interface EventClusterQuery {
    fun clusters(ids: Collection<UUID>): List<EventClusterView>

    fun membershipsOf(articleIds: Collection<UUID>): List<ClusterMembershipView>

    fun members(clusterId: UUID): List<ClusterMembershipView>

    fun openedSince(
        since: Instant,
        kind: ClusterKindView? = null,
        marketWide: Boolean? = null,
    ): List<EventClusterView>

    fun recentForSymbol(
        symbol: Symbol,
        market: Market,
        since: Instant,
        limit: Int,
    ): List<EventClusterView>

    fun stats(since: Instant): ClusterStatsView
}
