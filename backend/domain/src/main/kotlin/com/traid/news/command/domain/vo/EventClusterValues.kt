package com.traid.news.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.EventCluster
import java.time.Instant
import java.util.UUID

/** 사건 묶음 안에서의 역할(ADR-0021 6절). */
enum class ClusterRole { NEW, REPEAT }

data class ClusterTarget(
    val market: Market,
    val symbol: Symbol?,
)

data class EventClusterMember(
    val clusterId: UUID,
    val articleId: UUID,
    val target: ClusterTarget,
    val algorithmVersion: String,
    val role: ClusterRole,
    val similarity: Double?,
    val matchedArticleId: UUID?,
    val joinedAt: Instant,
)

/** 본문은 없다. */
data class ClusterArticle(
    val id: UUID,
    val sourceType: SourceType,
    val kind: ArticleKind,
    val language: Language,
    val title: String,
    val summary: String,
    val url: String,
    val publishedAt: Instant,
)

data class OpenCluster(
    val cluster: EventCluster,
    val recentMembers: List<ClusterArticle>,
    val lastPublishedAt: Instant,
)

/** cluster-v2(ADR-0030)에서 검색으로 찾은, 이미 묶인 (기사, 대상)과 그 묶음. */
data class EmbeddingNeighbor(
    val articleId: UUID,
    val clusterId: UUID,
    val similarity: Double,
)

data class ClusterAssignment(
    val member: EventClusterMember,
    val cluster: EventCluster?,
)
