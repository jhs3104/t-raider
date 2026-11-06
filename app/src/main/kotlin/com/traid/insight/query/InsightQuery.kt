package com.traid.insight.query

import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class ThemeRow(
    val themeId: String,
    val name: String,
    val articles7d: Int,
    /** 직전 7일 대비 상대 변화(0.5 = +50%). 직전 7일이 0건이면 null. */
    val growth: BigDecimal?,
    /** 호재 / (판단 보류를 뺀 전체 판정). 판정이 없으면 null. */
    val positiveRatio: BigDecimal?,
    val symbols: List<Symbol>,
)

data class BriefingView(
    /** GeopoliticsCategory 상수 이름. */
    val category: String,
    val categoryLabel: String,
    val summary: String,
    /** POSITIVE / NEGATIVE / NEUTRAL. */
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
    /** PROPOSED / APPROVED / REJECTED. */
    val status: String,
)

interface InsightQuery {
    fun themeBoard(now: Instant): List<ThemeRow>

    /** 카테고리마다 가장 최근 브리핑. */
    fun briefings(): List<BriefingView>

    fun candidates(): List<ThemeCandidateView>
}
