package com.traid.evaluation.command.domain.vo

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.sqrt

/** 수익률은 소수 비율(0.01 = 1%)이다. */
data class SampleSummary(
    val n: Int,
    val mean: BigDecimal?,
    val ci95Lower: BigDecimal?,
) {
    companion object {
        private const val Z95 = 1.96
        private const val SCALE = 6
        private val HUNDRED = BigDecimal(100)

        /** 비용은 왕복 퍼센트다(0.3 = 0.3%). */
        fun netOfCost(
            excess: BigDecimal,
            roundTripCostPct: BigDecimal,
        ): BigDecimal = excess.subtract(roundTripCostPct.divide(HUNDRED, MathContext.DECIMAL64))

        fun of(values: List<BigDecimal>): SampleSummary {
            if (values.isEmpty()) return SampleSummary(0, null, null)
            val xs = values.map { it.toDouble() }
            val n = xs.size
            val mean = xs.average()
            val lower =
                if (n < 2) {
                    null
                } else {
                    val variance = xs.sumOf { (it - mean) * (it - mean) } / (n - 1)
                    mean - Z95 * sqrt(variance) / sqrt(n.toDouble())
                }
            return SampleSummary(n, scale(mean), lower?.let(::scale))
        }

        private fun scale(x: Double): BigDecimal = BigDecimal(x).setScale(SCALE, RoundingMode.HALF_UP)
    }
}
