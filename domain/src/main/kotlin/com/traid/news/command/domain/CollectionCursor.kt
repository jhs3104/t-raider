package com.traid.news.command.domain

import java.time.Instant

data class CollectionCursor(
    val sourceType: SourceType,
    val lastCollectedUntil: Instant,
)
