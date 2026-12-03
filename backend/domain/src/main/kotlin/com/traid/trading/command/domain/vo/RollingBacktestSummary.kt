package com.traid.trading.command.domain.vo

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

/** 시작일을 옮기는 백테스트의 창 하나(ADR-0033). */
data class RollingWindow(
    val from: LocalDate,
    val to: LocalDate,
    val tradeCount: Int,
    val netPnlKrw: BigDecimal,
    val maxDrawdownKrw: BigDecimal,
    val winRate: BigDecimal?,
)

/**
 * 창들은 서로 많이 겹치므로 독립된 표본이 아니다. 통계 검정이 아니라 시작일에 따라 무너지지 않는가를 본다(ADR-0033).
 */
data class RollingBacktestSummary(
    val windows: Int,
    val positiveWindows: Int,
    val medianNetPnlKrw: BigDecimal?,
    val medianMaxDrawdownKrw: BigDecimal?,
    val drawdownLimitKrw: BigDecimal,
) {
    val medianPositive: Boolean get() = medianNetPnlKrw != null && medianNetPnlKrw.signum() > 0

    val mostlyPositive: Boolean get() = windows > 0 && positiveWindows * POSITIVE_SHARE_DENOMINATOR >= windows * POSITIVE_SHARE_NUMERATOR

    val drawdownWithinLimit: Boolean get() = medianMaxDrawdownKrw != null && medianMaxDrawdownKrw <= drawdownLimitKrw

    val passed: Boolean get() = medianPositive && mostlyPositive && drawdownWithinLimit

    companion object {
        /** ADR-0033에 미리 적은 기준: 창의 2/3 이상이 순손익 > 0, 최대 낙폭 중앙값이 하루 손실 한도의 5배 안. 결과를 보고 바꾸지 않는다. */
        const val POSITIVE_SHARE_NUMERATOR = 2
        const val POSITIVE_SHARE_DENOMINATOR = 3
        const val DRAWDOWN_DAILY_LOSS_MULTIPLE = 5

        fun of(
            windows: List<RollingWindow>,
            dailyLossKrw: BigDecimal,
        ): RollingBacktestSummary =
            RollingBacktestSummary(
                windows = windows.size,
                positiveWindows = windows.count { it.netPnlKrw.signum() > 0 },
                medianNetPnlKrw = median(windows.map { it.netPnlKrw }),
                medianMaxDrawdownKrw = median(windows.map { it.maxDrawdownKrw }),
                drawdownLimitKrw = dailyLossKrw.multiply(BigDecimal(DRAWDOWN_DAILY_LOSS_MULTIPLE)),
            )

        private fun median(xs: List<BigDecimal>): BigDecimal? {
            if (xs.isEmpty()) return null
            val sorted = xs.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) {
                sorted[mid]
            } else {
                sorted[mid - 1].add(sorted[mid]).divide(BigDecimal(2), MathContext.DECIMAL64)
            }
        }
    }
}
