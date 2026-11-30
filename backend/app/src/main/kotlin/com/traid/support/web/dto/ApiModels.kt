package com.traid.support.web.dto

import java.math.BigDecimal
import java.time.Instant

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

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
    val judgment: JudgmentDto?,
    val otherJudgments: List<JudgmentDto>,
    val sources: List<ArticleSourceDto>,
)

data class ArticleSourceDto(
    val sourceType: String,
    val publisher: String?,
    val url: String,
)

data class ThemeRowDto(
    val themeId: String,
    val name: String,
    val articles7d: Int,
    val growth: BigDecimal?,
    val positiveRatio: BigDecimal?,
    val symbols: List<NewsSymbolDto>,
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
    val embeddingClustering: EmbeddingClusteringStatusDto,
)

/** 사건 묶기 cluster-v2(ADR-0030, 0031). 꺼져 있으면 묶기가 없고 offReason이 그 이유다. */
data class EmbeddingClusteringStatusDto(
    val algorithmVersion: String,
    val modelId: String?,
    val enabled: Boolean,
    val offReason: String?,
)
