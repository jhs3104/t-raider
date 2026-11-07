package com.traid.support.web

import java.math.BigDecimal
import java.time.Instant

/** 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다. */
data class IndexDto(
    val id: String,
    val label: String,
    val value: BigDecimal?,
    val change: BigDecimal?,
    val changeRate: BigDecimal?,
    val status: String?,
    val statusLabel: String?,
    val source: String,
    val configured: Boolean,
    val asOf: Instant?,
)

data class UsImpactDto(
    val nasdaqChangeRate: BigDecimal?,
    val nightFuturesChangeRate: BigDecimal?,
    val text: String,
)

data class NewsSymbolDto(
    val symbol: String,
    val name: String,
)

data class JudgmentDto(
    val modelId: String,
    val verdict: String,
    val label: String,
    val probability: BigDecimal,
    val withheld: Boolean,
    val reason: String?,
    val late: Boolean,
)

data class NewsItemDto(
    val articleId: String,
    val title: String,
    val url: String,
    val publisher: String?,
    val sourceType: String,
    val publishedAt: Instant,
    val symbols: List<NewsSymbolDto>,
    val owned: Boolean,
    /** 주 판정자의 판정. 아직 없으면 null("판정 대기"). */
    val judgment: JudgmentDto?,
    val otherJudgments: List<JudgmentDto>,
)

data class ThemeRowDto(
    val themeId: String,
    val name: String,
    val articles7d: Int,
    val growth: BigDecimal?,
    val positiveRatio: BigDecimal?,
    val symbols: List<String>,
)

data class BriefingDto(
    val category: String,
    val categoryLabel: String,
    val summary: String,
    val krImpact: String,
    val usImpact: String,
    val sourceArticleIds: List<String>,
    val generatedAt: Instant,
    val modelId: String,
)

data class ThemeCandidateDto(
    val name: String,
    val firstSeenAt: Instant,
    val articleCount: Int,
    val status: String,
)

data class SourceStatusDto(
    val name: String,
    val configured: Boolean,
    val lastSuccessAt: Instant?,
    val lastError: String?,
)

data class GapDto(
    val source: String,
    val query: String?,
    val from: Instant,
    val to: Instant,
    val reason: String,
)

data class ModelStatusDto(
    val modelId: String,
    val enabled: Boolean,
    val callsThisMonth: Int,
    val limit: Int?,
)

data class OverviewDto(
    val asOf: Instant,
    val indices: List<IndexDto>,
    val usImpact: UsImpactDto,
    val news: List<NewsItemDto>,
    val themes: List<ThemeRowDto>,
    val briefings: List<BriefingDto>,
    val sources: List<SourceStatusDto>,
)

data class StatusDto(
    val sources: List<SourceStatusDto>,
    val gaps: List<GapDto>,
    val models: List<ModelStatusDto>,
)

data class CandleDto(
    val time: Instant,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
)

/** 차트에 찍는 판정 표시. */
data class CandleJudgmentDto(
    val articleId: String,
    val title: String,
    val modelId: String,
    val verdict: String,
    val label: String,
    val probability: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val publishedAt: Instant,
    val judgedAt: Instant,
)

data class CandlesDto(
    val candles: List<CandleDto>,
    val judgments: List<CandleJudgmentDto>,
)

data class AccuracyRowDto(
    val key: String,
    val judged: Int,
    val hits: Int,
    val hitRate: BigDecimal?,
)

data class AccuracyDto(
    val horizon: Int,
    val includeLate: Boolean,
    val byModel: List<AccuracyRowDto>,
    val byProbabilityBucket: List<AccuracyRowDto>,
    val byMarket: List<AccuracyRowDto>,
)

data class WatchlistItemDto(
    val symbol: String,
    val market: String,
    val name: String,
    val addedAt: Instant,
)

data class WatchlistRequest(
    val symbol: String?,
    val market: String?,
    val name: String?,
)

data class ErrorDto(
    val error: String,
)

data class SeriesPointDto(
    val time: Instant,
    val value: BigDecimal,
)

data class GlobalIndicatorDto(
    val id: String,
    val label: String,
    val unit: String,
    val note: String?,
    val value: BigDecimal?,
    val change: BigDecimal?,
    val changeRate: BigDecimal?,
    val asOf: Instant?,
    val granularity: String,
    val series: List<SeriesPointDto>,
    val source: String,
    val configured: Boolean,
    val status: String?,
    val statusLabel: String?,
)

data class IndicatorGroupDto(
    val id: String,
    val label: String,
    val indicators: List<GlobalIndicatorDto>,
)

data class GlobalIndicatorsDto(
    val asOf: Instant,
    val groups: List<IndicatorGroupDto>,
)
