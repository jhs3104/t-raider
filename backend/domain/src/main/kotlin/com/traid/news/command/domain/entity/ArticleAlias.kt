package com.traid.news.command.domain.entity

import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.SourceType
import java.time.Instant
import java.util.UUID

/** 같은 기사의 다른 출처(ADR-0025). 기사 줄과 따로 저장하고 기사 줄은 바꾸지 않는다. */
data class ArticleAlias(
    val externalKey: ExternalKey,
    val sourceType: SourceType,
    val url: String,
    val articleId: UUID,
    val collectedAt: Instant,
)
