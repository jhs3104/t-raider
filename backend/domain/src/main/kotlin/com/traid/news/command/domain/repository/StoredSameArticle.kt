package com.traid.news.command.domain.repository

import com.traid.news.command.domain.vo.SameArticleKey
import java.time.Instant
import java.util.UUID

data class StoredSameArticle(
    val id: UUID,
    val key: SameArticleKey,
    val collectedAt: Instant,
)
