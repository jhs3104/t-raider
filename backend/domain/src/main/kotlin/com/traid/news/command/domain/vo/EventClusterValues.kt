package com.traid.news.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.EventCluster
import com.traid.news.command.domain.service.ClusterArticlesPolicyService
import java.time.Instant
import java.util.UUID

/** 사건 묶음 안에서의 역할 (ADR-0021 6절). 묶음을 연 (기사, 대상)은 [NEW], 이미 있던 묶음에 든 것은 [REPEAT](반복 기사)다. */
enum class ClusterRole { NEW, REPEAT }

/** 묶는 단위의 대상: 종목 하나 또는 시장 전체([symbol]이 null). 판정의 대상과 같다. */
data class ClusterTarget(
    val market: Market,
    val symbol: Symbol?,
)

/** (기사, 대상)이 어느 묶음에 들었는지. [similarity]는 들어갈 때 견준 값이고 묶음을 연 기사는 null이다. */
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

/** 묶기에 쓰는 기사의 사실(제목, 요약, 링크, 출처, 발행 시각). 본문은 없다. */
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

/** 열린 묶음과 그 최근 구성원(발행이 늦은 것부터 최대 [ClusterArticlesPolicyService.RECENT_MEMBERS]개). */
data class OpenCluster(
    val cluster: EventCluster,
    val recentMembers: List<ClusterArticle>,
    /** 마지막 구성원의 발행 시각. */
    val lastPublishedAt: Instant,
)

/** 배정 결과. [cluster]는 새로 연 묶음일 때만 있다. */
data class ClusterAssignment(
    val member: EventClusterMember,
    val cluster: EventCluster?,
)
