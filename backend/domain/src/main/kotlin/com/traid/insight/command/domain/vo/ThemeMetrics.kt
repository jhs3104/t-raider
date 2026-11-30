package com.traid.insight.command.domain.vo

import java.math.BigDecimal
import java.math.MathContext

/**
 * 테마 하나의 최근 기사 흐름. 최근 7일과 직전 7일의 기사 수, 최근 7일 기사의 판정 방향(판단 보류는 만드는 쪽에서 미리 뺀다)을 담고,
 * 증가율과 호재 비율은 이 값에서 계산한다.
 */
data class ThemeMetrics(
    val last7: Int,
    val prior7: Int,
    val directions: List<ImpactDirection>,
) {
    /** 직전 7일 대비 최근 7일 기사 수의 상대 변화. 직전 7일이 0건이면 null. */
    val growth: BigDecimal?
        get() = if (prior7 == 0) null else BigDecimal(last7 - prior7).divide(BigDecimal(prior7), MathContext.DECIMAL64)

    /** 호재 수 / 전체 수(중립 포함). 비어 있으면 null. */
    val positiveRatio: BigDecimal?
        get() =
            if (directions.isEmpty()) {
                null
            } else {
                BigDecimal(directions.count { it == ImpactDirection.POSITIVE }).divide(BigDecimal(directions.size), MathContext.DECIMAL64)
            }
}
