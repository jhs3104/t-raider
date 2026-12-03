package com.traid.trading.command.domain.vo

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SignalScoreSummaryTest {
    private val from = LocalDate.of(2026, 1, 1)
    private val to = LocalDate.of(2026, 1, 4)

    private fun s(
        day: Int,
        pct: String,
    ) = LocalDate.of(2026, 1, day) to BigDecimal(pct)

    @Test
    fun signalsOnTheSameDayAreAveragedFirstAndTheIntervalIsOverDays() {
        val summary = SignalScoreSummary.of(listOf(s(1, "1"), s(1, "1"), s(1, "4"), s(3, "-1")), from, to)
        assertEquals(4, summary.signals)
        assertEquals(2, summary.days)
        assertEquals(0, BigDecimal("0.5").compareTo(summary.meanExcessOverMembersPct), "mean of day means (2, -1), not of signals")
        val sd = sqrt(((2.0 - 0.5) * (2.0 - 0.5) + (-1.0 - 0.5) * (-1.0 - 0.5)) / 1)
        val half = 1.96 * sd / sqrt(2.0)
        assertEquals(0.5 - half, summary.ci95LowerPct!!.toDouble(), 1e-4)
        assertEquals(0.5 + half, summary.ci95UpperPct!!.toDouble(), 1e-4)
        assertEquals(0, BigDecimal("2").compareTo(summary.firstHalfMeanPct))
        assertEquals(0, BigDecimal("-1").compareTo(summary.secondHalfMeanPct))
        assertFalse(summary.passed)
    }

    @Test
    fun anEmptyOrSingleDaySampleHasNoInterval() {
        val empty = SignalScoreSummary.of(emptyList(), from, to)
        assertEquals(0, empty.signals)
        assertNull(empty.meanExcessOverMembersPct)
        assertNull(empty.ci95LowerPct)
        assertFalse(empty.passed)
        val one = SignalScoreSummary.of(listOf(s(2, "3")), from, to)
        assertEquals(0, BigDecimal("3").compareTo(one.meanExcessOverMembersPct))
        assertNull(one.ci95LowerPct)
        assertNull(one.secondHalfMeanPct)
    }

    private fun sample(
        perDay: Int,
        days: Int,
        first: String,
        second: String,
    ): List<Pair<LocalDate, BigDecimal>> {
        val start = LocalDate.of(2025, 1, 1)
        return (0 until days).flatMap { d ->
            val pct = if (d < days / 2) first else second
            List(perDay) { i -> start.plusDays(d.toLong()) to BigDecimal(pct).add(BigDecimal(if (i % 2 == 0) "0.1" else "-0.1")) }
        }
    }

    private fun summaryOf(rows: List<Pair<LocalDate, BigDecimal>>) =
        SignalScoreSummary.of(rows, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 1).plusDays(99))

    @Test
    fun passingNeedsThreeHundredSignalsAPositiveMeanAndLowerBoundAndBothHalvesPositive() {
        assertEquals(300, SignalScoreSummary.MIN_SIGNALS)
        val enough = summaryOf(sample(perDay = 3, days = 100, first = "0.5", second = "0.4"))
        assertEquals(300, enough.signals)
        assertTrue(enough.passed)

        assertFalse(summaryOf(sample(perDay = 3, days = 100, first = "0.5", second = "0.4").drop(1)).passed, "299 signals")
        assertFalse(summaryOf(sample(perDay = 3, days = 100, first = "1.5", second = "-0.2")).passed, "the later half is negative")
        val noisy =
            sample(perDay = 3, days = 100, first = "0.5", second = "0.4").mapIndexed { i, (d, v) ->
                d to v.add(BigDecimal(if ((i / 3) % 2 == 0) "6" else "-6"))
            }
        val wide = summaryOf(noisy)
        assertTrue(wide.meanExcessOverMembersPct!! > BigDecimal.ZERO)
        assertTrue(wide.ci95LowerPct!! <= BigDecimal.ZERO)
        assertFalse(wide.passed, "the lower bound is not above zero")
    }
}
