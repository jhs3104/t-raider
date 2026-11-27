package com.traid.support.web

import com.traid.account.query.DrawingPointView
import com.traid.market.query.CandleView
import com.traid.market.query.ChartLevelsView
import com.traid.market.query.SeriesPointView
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
    /**
     * 이 기사를 준 출처들(ADR-0025). 첫 항목은 기사 줄 자신(대표), 그 뒤는 같은 기사의 다른 출처(수집 순).
     * 기사 url이 비어 있으면 화면은 여기서 처음으로 url이 있는 것을 원문 링크로 쓴다.
     */
    val sources: List<ArticleSourceDto>,
)

/** 기사를 준 출처 하나. 다른 출처의 발행사는 저장하지 않아 null이다. */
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

/**
 * name은 종목명(못 찾으면 null), nextBefore는 더 이전 봉을 받을 때 `before`로 넘기는 시각(없으면 null).
 * `before`로 받은 쪽에는 name과 judgments, primaryModelId, judgmentsFrom을 채우지 않는다.
 */
data class CandlesDto(
    val candles: List<CandleView>,
    val judgments: List<CandleJudgmentDto>,
    val name: String? = null,
    val nextBefore: Instant? = null,
    /** 거래소 이름(KOSPI, KOSDAQ, NASDAQ, NYSE, AMEX). 모르면 null. */
    val exchange: String? = null,
    /** 받은 봉으로 계산한 지지·저항선과 추세선(계산값, AI 판단 아님). `before`로 받은 쪽에는 없다. */
    val levels: ChartLevelsView? = null,
    /** 주 판정자의 모델 ID. */
    val primaryModelId: String? = null,
    /**
     * 이 시각 이후에 발행된 기사의 판정은 judgments에 빠짐없이 들어 있다.
     * 기사 상한에 걸렸을 때만 값이 있다: 포함된 가장 오래된 기사의 발행 시각(그 앞 봉의 판정은 빠졌을 수 있다). 걸리지 않았으면 null.
     */
    val judgmentsFrom: Instant? = null,
)

data class DrawingRequest(
    val interval: String? = null,
    val kind: String? = null,
    val price: Double? = null,
    val from: DrawingPointView? = null,
    val to: DrawingPointView? = null,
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
    /** 모델별 통계를 판정이 기준 가격 시각보다 먼저 끝난 것으로 좁힌 값. */
    val actionableByModel: List<AccuracyRowDto> = emptyList(),
    /** 차트 판정의 5거래일 적중률. 기사 판정 통계와 섞지 않는다. */
    val chartJudgment: List<ChartAccuracyRowDto> = emptyList(),
)

data class ChartAccuracyRowDto(
    val key: String,
    val judged: Int,
    val hits: Int,
    val hitRate: BigDecimal?,
    val withheld: Int,
)

data class ChartJudgmentDto(
    val id: String,
    val symbol: String,
    val exchange: String?,
    val asOfBar: java.time.LocalDate,
    val modelId: String,
    val promptVersion: String,
    val direction: String,
    val directionLabel: String,
    val probability: BigDecimal,
    val withheld: Boolean,
    val reasons: List<String>,
    val keyLevel: Double?,
    val judgedAt: Instant,
)

data class ChartJudgmentsDto(
    /** 차트 판정 모델이 설정돼 있는지. false면 요청 단추를 막는다. */
    val enabled: Boolean,
    val modelId: String?,
    val judgments: List<ChartJudgmentDto>,
)

data class ChartJudgmentCreatedDto(
    /** false면 같은 기준 봉을 이미 판정한 기록을 그대로 돌려준 것이다. */
    val created: Boolean,
    val judgment: ChartJudgmentDto,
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
