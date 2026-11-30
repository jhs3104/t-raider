package com.traid.judgment.api.dto

import java.math.BigDecimal
import java.time.Instant

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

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
