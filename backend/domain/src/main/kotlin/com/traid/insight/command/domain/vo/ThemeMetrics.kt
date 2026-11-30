package com.traid.insight.command.domain.vo

import java.math.BigDecimal
import java.math.MathContext

/** 판단 보류는 만드는 쪽에서 미리 뺀다. */
data class ThemeMetrics(
    val last7: Int,
    val prior7: Int,
    val directions: List<ImpactDirection>,
) {
    val growth: BigDecimal?
        get() = if (prior7 == 0) null else BigDecimal(last7 - prior7).divide(BigDecimal(prior7), MathContext.DECIMAL64)

    val positiveRatio: BigDecimal?
        get() =
            if (directions.isEmpty()) {
                null
            } else {
                BigDecimal(directions.count { it == ImpactDirection.POSITIVE }).divide(BigDecimal(directions.size), MathContext.DECIMAL64)
            }
}
