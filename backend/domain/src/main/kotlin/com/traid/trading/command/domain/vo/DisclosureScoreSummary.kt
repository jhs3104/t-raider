package com.traid.trading.command.domain.vo

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.sqrt

/** 양쪽 신뢰구간의 수준과 정규분포 z값. 97.5%는 진입 후보 둘에 95%를 나눈 것이다(본페로니, ADR-0034 3절). */
enum class DisclosureConfidence(
    val z: Double,
) {
    CI95(1.96),
    CI975(2.241403),
}

/**
 * 공시 신호 채점의 통계. [SignalScoreSummary]와 같은 방법이다: 같은 날 신호는 날짜별로 먼저 평균하고,
 * 평균과 신뢰구간은 그 날짜 평균들로 낸다. 퍼센트 단위이고 초과수익은 국내 구성 종목 균등 평균 대비다(ScoredDisclosure).
 */
data class DisclosureScoreSummary(
    val signals: Int,
    val days: Int,
    val meanExcessOverMembersPct: BigDecimal?,
    val ci95LowerPct: BigDecimal?,
    val ci95UpperPct: BigDecimal?,
    val ci975LowerPct: BigDecimal?,
    val ci975UpperPct: BigDecimal?,
    val firstHalfMeanPct: BigDecimal?,
    val secondHalfMeanPct: BigDecimal?,
) {
    fun lower(level: DisclosureConfidence): BigDecimal? = if (level == DisclosureConfidence.CI95) ci95LowerPct else ci975LowerPct

    fun upper(level: DisclosureConfidence): BigDecimal? = if (level == DisclosureConfidence.CI95) ci95UpperPct else ci975UpperPct

    companion object {
        private const val SCALE = 6

        /** 앞 절반은 [from]부터 기간 길이의 절반 날짜 전까지다. */
        fun of(
            samples: List<Pair<LocalDate, BigDecimal>>,
            from: LocalDate,
            to: LocalDate,
        ): DisclosureScoreSummary {
            val byDay =
                samples
                    .groupBy({ it.first }, { it.second.toDouble() })
                    .toSortedMap()
                    .map { (day, xs) -> day to xs.average() }
            val means = byDay.map { it.second }
            val mean = means.takeIf { it.isNotEmpty() }?.average()
            val sd =
                if (means.size < 2) {
                    null
                } else {
                    sqrt(means.sumOf { (it - mean!!) * (it - mean) } / (means.size - 1))
                }

            // SignalScoreSummary와 같은 순서로 계산해야 같은 표본에서 소수 여섯째 자리까지 같다.
            fun bound(
                level: DisclosureConfidence,
                sign: Int,
            ) = sd?.let {
                val half = level.z * it / sqrt(means.size.toDouble())
                scale(if (sign < 0) mean!! - half else mean!! + half)
            }
            val mid = from.plusDays((ChronoUnit.DAYS.between(from, to) + 1) / 2)
            val first = byDay.filter { it.first.isBefore(mid) }.map { it.second }
            val second = byDay.filter { !it.first.isBefore(mid) }.map { it.second }
            return DisclosureScoreSummary(
                signals = samples.size,
                days = byDay.size,
                meanExcessOverMembersPct = mean?.let(::scale),
                ci95LowerPct = bound(DisclosureConfidence.CI95, -1),
                ci95UpperPct = bound(DisclosureConfidence.CI95, 1),
                ci975LowerPct = bound(DisclosureConfidence.CI975, -1),
                ci975UpperPct = bound(DisclosureConfidence.CI975, 1),
                firstHalfMeanPct = first.takeIf { it.isNotEmpty() }?.average()?.let(::scale),
                secondHalfMeanPct = second.takeIf { it.isNotEmpty() }?.average()?.let(::scale),
            )
        }

        private fun scale(x: Double): BigDecimal = BigDecimal(x).setScale(SCALE, RoundingMode.HALF_UP)
    }
}

/** 진입 후보는 초과수익이 0보다 커야, 관문 후보(사지 않기)는 0보다 작아야 통과한다. 공매도는 하지 않는다. */
enum class DisclosureSignalUse { ENTRY, GATE }

/** 공시 종류마다 미리 적은 통과 기준(ADR-0034 3절). 결과를 보고 바꾸지 않는다. */
data class DisclosureScoreCriteria(
    val kind: DisclosureSignalKind,
    val use: DisclosureSignalUse,
    val minSignals: Int,
    val confidence: DisclosureConfidence,
    val bothHalves: Boolean,
) {
    /** 진입 후보는 signals, mean, ci, halves 넷이고 관문 후보는 앞의 셋이다. 값이 없으면 false다. */
    fun checks(summary: DisclosureScoreSummary): Map<String, Boolean> {
        val want = if (use == DisclosureSignalUse.ENTRY) 1 else -1

        fun right(x: BigDecimal?) = x != null && x.signum() == want
        return buildMap {
            put("signals", summary.signals >= minSignals)
            put("mean", right(summary.meanExcessOverMembersPct))
            put("ci", right(if (use == DisclosureSignalUse.ENTRY) summary.lower(confidence) else summary.upper(confidence)))
            if (bothHalves) put("halves", right(summary.firstHalfMeanPct) && right(summary.secondHalfMeanPct))
        }
    }

    fun passed(summary: DisclosureScoreSummary): Boolean = checks(summary).values.all { it }

    companion object {
        fun of(kind: DisclosureSignalKind): DisclosureScoreCriteria =
            when (kind) {
                DisclosureSignalKind.SHAREHOLDER_RETURN, DisclosureSignalKind.SUPPLY_CONTRACT ->
                    DisclosureScoreCriteria(kind, DisclosureSignalUse.ENTRY, 300, DisclosureConfidence.CI975, bothHalves = true)
                DisclosureSignalKind.DILUTION ->
                    DisclosureScoreCriteria(kind, DisclosureSignalUse.GATE, 30, DisclosureConfidence.CI95, bothHalves = false)
            }
    }
}
