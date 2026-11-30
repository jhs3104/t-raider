package com.traid.insight.command.domain.entity

import java.time.Instant
import java.util.UUID

data class ThemeAssignment(
    val articleId: UUID,
    val themeId: String,
    val publishedAt: Instant,
)
