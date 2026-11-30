package com.traid.market.api.dto

import com.traid.market.query.CandleView
import com.traid.market.query.ChartLevelsView
import com.traid.market.query.SeriesPointView
import java.math.BigDecimal
import java.time.Instant

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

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
    val candles: List<CandleView>,
    val judgments: List<CandleJudgmentDto>,
    val name: String? = null,
    val nextBefore: Instant? = null,
    val exchange: String? = null,
    /** 계산값이고 AI 판단이 아니다. */
    val levels: ChartLevelsView? = null,
    val primaryModelId: String? = null,
    val judgmentsFrom: Instant? = null,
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
    val series: List<SeriesPointView>,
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

data class StockSearchItemDto(
    val symbol: String,
    val market: String,
    val name: String,
    val exchange: String?,
)

data class HeatmapItemDto(
    val symbol: String,
    val name: String,
    val weight: Double,
    val changeRate: Double?,
)

data class HeatmapSectorDto(
    val name: String,
    val items: List<HeatmapItemDto>,
)

data class HeatmapDto(
    val index: String,
    val label: String,
    val asOf: Instant?,
    val source: String,
    val sessionStatus: String,
    val sessionLabel: String,
    val sectors: List<HeatmapSectorDto>,
)
