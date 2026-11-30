package com.traid.insight.query

import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class ThemeRow(
    val themeId: String,
    val name: String,
    val articles7d: Int,
    val growth: BigDecimal?,
    val positiveRatio: BigDecimal?,
    val symbols: List<Symbol>,
)

data class BriefingView(
    val category: String,
    val categoryLabel: String,
    val summary: String,
    val krImpact: String,
    val usImpact: String,
    val sourceArticleIds: List<UUID>,
    val generatedAt: Instant,
    val modelId: String,
)

data class ThemeCandidateView(
    val name: String,
    val firstSeenAt: Instant,
    val articleCount: Int,
    val status: String,
)

interface InsightQuery {
    fun themeBoard(now: Instant): List<ThemeRow>

    fun briefings(): List<BriefingView>

    fun candidates(): List<ThemeCandidateView>
}
