package com.traid.news.command.domain.entity

import com.traid.news.command.domain.vo.SourceType
import java.time.Instant

data class CollectionCursor(
    val sourceType: SourceType,
    val lastCollectedUntil: Instant,
)
