package com.traid.market.command.domain.entity

import java.math.BigDecimal
import java.time.Instant

/** observedAt은 출처가 말하는 값의 시각(asOf)이고, 기록한 시각이 아니다. */
data class IndicatorObservation(
    val indicatorId: String,
    val observedAt: Instant,
    val value: BigDecimal,
    val changeRate: BigDecimal?,
    val source: String,
)
