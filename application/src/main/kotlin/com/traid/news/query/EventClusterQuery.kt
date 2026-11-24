package com.traid.news.query

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.util.UUID

/** 사건 묶음 안의 역할 (ADR-0021 6절). 묶음을 연 (기사, 대상)은 NEW, 이미 있던 묶음에 든 것은 REPEAT(반복 기사)다. */
enum class ClusterRoleView { NEW, REPEAT }

enum class ClusterKindView { NEWS, DISCLOSURE }

/** 사건 묶음 하나. 시장 전체 묶음은 [symbol]이 null이다. [articleCount]는 지금까지 든 구성원 수다. */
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

/** (기사, 대상)이 든 묶음. */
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

/** 묶기 통계: 묶음 크기 분포(크기 → 묶음 수), 반복 비율, 애매한 쌍(유사도 0.3~0.5로 든 것) 수. */
data class ClusterStatsView(
    val clusters: Int,
    val members: Int,
    val repeats: Int,
    val ambiguousJoins: Int,
    val sizeDistribution: Map<Int, Int>,
)

/** 다른 컨텍스트에 공개하는 사건 묶음 조회 (ADR-0021 1절). */
interface EventClusterQuery {
    fun clusters(ids: Collection<UUID>): List<EventClusterView>

    /** 기사들이 든 묶음(대상마다 한 줄). */
    fun membershipsOf(articleIds: Collection<UUID>): List<ClusterMembershipView>

    fun members(clusterId: UUID): List<ClusterMembershipView>

    /** 첫 기사 발행이 [since] 이후인 묶음. [kind]가 null이면 둘 다, [marketWide]가 true면 시장 전체만, false면 종목만, null이면 둘 다. */
    fun openedSince(
        since: Instant,
        kind: ClusterKindView? = null,
        marketWide: Boolean? = null,
    ): List<EventClusterView>

    /** 그 종목의 묶음 중 첫 기사 발행이 [since] 이후인 것, 최근 것부터 [limit]개. */
    fun recentForSymbol(
        symbol: Symbol,
        market: Market,
        since: Instant,
        limit: Int,
    ): List<EventClusterView>

    fun stats(since: Instant): ClusterStatsView
}
