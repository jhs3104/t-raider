package com.traid.market.command.domain.entity

import java.math.BigDecimal
import java.time.Instant

/**
 * 어느 시각의 지표 값 한 점. 규칙과 백테스트가 "T 시각에 값이 얼마였나"를 물을 수 있도록 남긴다.
 * observedAt은 출처가 말하는 값의 시각(asOf)이고, 기록한 시각이 아니다. changeRate는 소수 비율이다.
 */
data class IndicatorObservation(
    val indicatorId: String,
    val observedAt: Instant,
    val value: BigDecimal,
    val changeRate: BigDecimal?,
    val source: String,
)
