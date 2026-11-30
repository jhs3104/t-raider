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
    /** 첫 기사가 지금 묶기 방식 전에 같은 대상으로 든 묶음. 없으면 null. */
    val priorCluster: PriorClusterView?,
    val algorithmVersion: String,
    val createdAt: Instant,
    val articleCount: Int,
)

/** 지금 묶기 방식 전의 묶음 하나와, 그 안에서 이 묶음의 첫 기사가 가진 역할. */
data class PriorClusterView(
    val clusterId: UUID,
    val firstArticleWasRepeat: Boolean,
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

/**
 * 새 묶음을 찾는 조회(openedSince, recentForSymbol, stats)는 지금 묶기 방식만, ID로 찾는 조회(clusters, members)는 방식과 상관없이 읽는다(ADR-0031 2절).
 * membershipsOf는 (기사, 대상)마다 지금 방식의 줄을, 없으면 그 전 방식의 줄을 돌려준다.
 */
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
