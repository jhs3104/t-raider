package com.traid.trading.command.domain.vo

import java.math.BigDecimal

/** 선과 ATR은 코드가 일봉에서 계산한 사실이고 AI 판단이 아니다. */
data class ChartFilterReading(
    val price: BigDecimal,
    val atr: Double,
    val resistance: Double?,
    val roomAtr: Double?,
    val fallingTrendline: Double?,
) {
    val belowFallingTrendline: Boolean get() = fallingTrendline != null && price.toDouble() < fallingTrendline
}

sealed interface ChartFilterResult {
    data class Passed(
        val reading: ChartFilterReading,
    ) : ChartFilterResult

    data class Rejected(
        val reason: String,
        val reading: ChartFilterReading?,
    ) : ChartFilterResult
}
