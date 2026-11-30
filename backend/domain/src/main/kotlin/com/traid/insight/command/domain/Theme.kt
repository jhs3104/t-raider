package com.traid.insight.command.domain

import com.traid.common.Symbol
import java.time.Instant
import java.util.UUID

/** 테마 한 개. 카탈로그는 themes.yml과 승인한 후보를 합친 것이다. symbols는 설정으로 정한 대표 종목. */
data class Theme(
    val id: String,
    val name: String,
    val keywords: List<String>,
    val symbols: List<Symbol> = emptyList(),
)

/** 기사가 테마에 속한다는 기록. publishedAt은 7일 집계용으로 기사에서 옮겨 둔 값. */
data class ThemeAssignment(
    val articleId: UUID,
    val themeId: String,
    val publishedAt: Instant,
)
