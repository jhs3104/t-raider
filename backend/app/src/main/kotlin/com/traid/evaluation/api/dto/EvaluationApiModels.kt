package com.traid.evaluation.api.dto

import java.math.BigDecimal

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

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
    val actionableByModel: List<AccuracyRowDto> = emptyList(),
    /** 차트 판정 적중률은 기사 판정 통계와 섞지 않는다. */
    val chartJudgment: List<ChartAccuracyRowDto> = emptyList(),
)

data class ChartAccuracyRowDto(
    val key: String,
    val judged: Int,
    val hits: Int,
    val hitRate: BigDecimal?,
    val withheld: Int,
)

data class LabelTargetRequest(
    val symbol: String? = null,
    val market: String? = null,
)

data class PutLabelRequest(
    val articleId: String? = null,
    val target: LabelTargetRequest? = null,
    val label: String? = null,
    val note: String? = null,
)

data class DeleteLabelRequest(
    val articleId: String? = null,
    val target: LabelTargetRequest? = null,
)
