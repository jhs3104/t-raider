package com.traid.news.command.domain

import java.time.Instant

data class CollectionGap(
    val sourceType: SourceType,
    val query: String?,
    val from: Instant,
    val to: Instant,
    val reason: String,
)
