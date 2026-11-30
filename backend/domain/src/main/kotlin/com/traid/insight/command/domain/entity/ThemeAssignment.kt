package com.traid.insight.command.domain.entity

import java.time.Instant
import java.util.UUID

/** 기사가 테마에 속한다는 기록. publishedAt은 7일 집계용으로 기사에서 옮겨 둔 값. */
data class ThemeAssignment(
    val articleId: UUID,
    val themeId: String,
    val publishedAt: Instant,
)
