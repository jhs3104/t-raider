package com.traid.trading.command.domain.vo

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.sqrt

/**
 * 신호 채점의 통계(ADR-0033). 같은 날 난 신호들은 서로 닮았으므로 날짜별로 먼저 평균을 내고,
 * 평균과 신뢰구간은 그 날짜 평균들로 낸다. 퍼센트 단위이고, 초과수익은 채점 대상 종목 균등 평균 대비다(ScoredSignal).
 */
data class SignalScoreSummary(
    val signals: Int,
    val days: Int,
    val meanExcessOverMembersPct: BigDecimal?,
    val ci95LowerPct: BigDecimal?,
    val ci95UpperPct: BigDecimal?,
    val firstHalfMeanPct: BigDecimal?,
    val secondHalfMeanPct: BigDecimal?,
) {
    val enoughSignals: Boolean get() = signals >= MIN_SIGNALS

    val passed: Boolean
        get() =
            enoughSignals &&
                listOf(meanExcessOverMembersPct, ci95LowerPct, firstHalfMeanPct, secondHalfMeanPct).all { it != null && it.signum() > 0 }

    companion object {
        /** ADR-0033에 미리 적은 통과 기준(ADR-0016 조건 2와 같은 숫자). 결과를 보고 바꾸지 않는다. */
        const val MIN_SIGNALS = 300
        private const val Z95 = 1.96
        private const val SCALE = 6

        /** 앞 절반은 [from]부터 기간 길이의 절반 날짜 전까지다. */
        fun of(
            samples: List<Pair<LocalDate, BigDecimal>>,
            from: LocalDate,
            to: LocalDate,
        ): SignalScoreSummary {
            val byDay =
                samples
                    .groupBy({ it.first }, { it.second.toDouble() })
                    .toSortedMap()
                    .map { (day, xs) -> day to xs.average() }
            val means = byDay.map { it.second }
            val mean = means.takeIf { it.isNotEmpty() }?.average()
            val half =
                if (means.size < 2) {
                    null
                } else {
                    val variance = means.sumOf { (it - mean!!) * (it - mean) } / (means.size - 1)
                    Z95 * sqrt(variance) / sqrt(means.size.toDouble())
                }
            val mid = from.plusDays((ChronoUnit.DAYS.between(from, to) + 1) / 2)
            val first = byDay.filter { it.first.isBefore(mid) }.map { it.second }
            val second = byDay.filter { !it.first.isBefore(mid) }.map { it.second }
            return SignalScoreSummary(
                signals = samples.size,
                days = byDay.size,
                meanExcessOverMembersPct = mean?.let(::scale),
                ci95LowerPct = half?.let { scale(mean!! - it) },
                ci95UpperPct = half?.let { scale(mean!! + it) },
                firstHalfMeanPct = first.takeIf { it.isNotEmpty() }?.average()?.let(::scale),
                secondHalfMeanPct = second.takeIf { it.isNotEmpty() }?.average()?.let(::scale),
            )
        }

        private fun scale(x: Double): BigDecimal = BigDecimal(x).setScale(SCALE, RoundingMode.HALF_UP)
    }
}
