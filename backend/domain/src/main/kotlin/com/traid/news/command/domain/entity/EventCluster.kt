package com.traid.news.command.domain.entity

import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterTarget
import java.time.Instant
import java.util.UUID

/** 같은 대상의 같은 사건을 다룬 기사들. 넣기만 한다. 기사 수는 저장하지 않고 조회로 센다. */
data class EventCluster(
    val id: UUID,
    val target: ClusterTarget,
    val kind: ArticleKind,
    val firstArticleId: UUID,
    val firstPublishedAt: Instant,
    val algorithmVersion: String,
    val createdAt: Instant,
)
