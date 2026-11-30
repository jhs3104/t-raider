package com.traid.insight.command.domain.service

import com.traid.insight.command.domain.vo.ImpactDirection
import java.math.BigDecimal
import java.math.MathContext

object ThemeMetrics {
    /** 직전 7일 대비 최근 7일 기사 수의 상대 변화. 직전 7일이 0건이면 null. */
    fun growth(
        last7: Int,
        prior7: Int,
    ): BigDecimal? = if (prior7 == 0) null else BigDecimal(last7 - prior7).divide(BigDecimal(prior7), MathContext.DECIMAL64)

    /** 호재 수 / 전체 수(중립 포함). 판단 보류는 호출하는 쪽에서 미리 뺀다. 비어 있으면 null. */
    fun positiveRatio(directions: List<ImpactDirection>): BigDecimal? =
        if (directions.isEmpty()) {
            null
        } else {
            BigDecimal(directions.count { it == ImpactDirection.POSITIVE }).divide(BigDecimal(directions.size), MathContext.DECIMAL64)
        }
}
