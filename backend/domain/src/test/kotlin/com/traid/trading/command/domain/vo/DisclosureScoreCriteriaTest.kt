package com.traid.trading.command.domain.vo

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DisclosureScoreCriteriaTest {
    private val start = LocalDate.of(2025, 1, 1)

    /** 하루에 [perDay]건, 날마다 같은 값. 날짜 평균은 [mean] ± [spread]가 번갈아 나온다. 앞 절반에 [firstShift]를 더한다. */
    private fun sample(
        days: Int,
        perDay: Int,
        mean: String,
        spread: String = "0.1",
        firstShift: String = "0",
    ): List<Pair<LocalDate, BigDecimal>> =
        (0 until days).flatMap { d ->
            val sign = if (d % 2 == 0) BigDecimal(spread) else BigDecimal(spread).negate()
            val shift = if (d < days / 2) BigDecimal(firstShift) else BigDecimal(firstShift).negate()
            List(perDay) { start.plusDays(d.toLong()) to BigDecimal(mean).add(sign).add(shift) }
        }

    private fun summaryOf(
        rows: List<Pair<LocalDate, BigDecimal>>,
        days: Int,
    ) = DisclosureScoreSummary.of(rows, start, start.plusDays(days - 1L))

    @Test
    fun theCriteriaAreFixedPerKindAsTheAdrWroteThemBeforeTheResults() {
        val shareholder = DisclosureScoreCriteria.of(DisclosureSignalKind.SHAREHOLDER_RETURN)
        val supply = DisclosureScoreCriteria.of(DisclosureSignalKind.SUPPLY_CONTRACT)
        val dilution = DisclosureScoreCriteria.of(DisclosureSignalKind.DILUTION)
        for (c in listOf(shareholder, supply)) {
            assertEquals(DisclosureSignalUse.ENTRY, c.use)
            assertEquals(300, c.minSignals)
            assertEquals(DisclosureConfidence.CI975, c.confidence)
            assertTrue(c.bothHalves)
        }
        assertEquals(DisclosureSignalUse.GATE, dilution.use)
        assertEquals(30, dilution.minSignals)
        assertEquals(DisclosureConfidence.CI95, dilution.confidence)
        assertFalse(dilution.bothHalves)
        assertEquals(1.96, DisclosureConfidence.CI95.z)
        assertEquals(2.241403, DisclosureConfidence.CI975.z, 1e-6)
    }

    @Test
    fun theSameSamplesGiveTheSameNumbersAsChartSignalScoring() {
        val rows =
            sample(days = 40, perDay = 2, mean = "0.3", spread = "1.7", firstShift = "0.4") +
                listOf(start.plusDays(3) to BigDecimal("5"), start.plusDays(39) to BigDecimal("-4"))
        val to = start.plusDays(39)
        val disclosure = DisclosureScoreSummary.of(rows, start, to)
        val chart = SignalScoreSummary.of(rows, start, to)
        assertEquals(chart.signals, disclosure.signals)
        assertEquals(chart.days, disclosure.days)
        assertEquals(chart.meanExcessOverMembersPct, disclosure.meanExcessOverMembersPct)
        assertEquals(chart.ci95LowerPct, disclosure.ci95LowerPct)
        assertEquals(chart.ci95UpperPct, disclosure.ci95UpperPct)
        assertEquals(chart.firstHalfMeanPct, disclosure.firstHalfMeanPct)
        assertEquals(chart.secondHalfMeanPct, disclosure.secondHalfMeanPct)
    }

    @Test
    fun theIntervalsAreOverDayMeansAtBothLevels() {
        val rows = listOf(start to BigDecimal("1"), start to BigDecimal("3"), start.plusDays(1) to BigDecimal("-1"))
        val s = summaryOf(rows, 2)
        assertEquals(3, s.signals)
        assertEquals(2, s.days)
        assertEquals(0, BigDecimal("0.5").compareTo(s.meanExcessOverMembersPct))
        val sd = sqrt(((2.0 - 0.5) * (2.0 - 0.5) + (-1.0 - 0.5) * (-1.0 - 0.5)) / 1)
        assertEquals(0.5 - 1.96 * sd / sqrt(2.0), s.ci95LowerPct!!.toDouble(), 1e-4)
        assertEquals(0.5 + 1.96 * sd / sqrt(2.0), s.ci95UpperPct!!.toDouble(), 1e-4)
        assertEquals(0.5 - 2.241403 * sd / sqrt(2.0), s.ci975LowerPct!!.toDouble(), 1e-4)
        assertEquals(0.5 + 2.241403 * sd / sqrt(2.0), s.ci975UpperPct!!.toDouble(), 1e-4)
        assertEquals(0, BigDecimal("2").compareTo(s.firstHalfMeanPct))
        assertEquals(0, BigDecimal("-1").compareTo(s.secondHalfMeanPct))
    }

    @Test
    fun anEmptyOrOneDaySampleHasNoIntervalAndPassesNothing() {
        val empty = summaryOf(emptyList(), 10)
        assertNull(empty.meanExcessOverMembersPct)
        assertNull(empty.ci975LowerPct)
        val one = summaryOf(listOf(start to BigDecimal("-3")), 10)
        assertNull(one.ci95UpperPct)
        for (kind in DisclosureSignalKind.entries) {
            assertFalse(DisclosureScoreCriteria.of(kind).passed(empty))
            assertFalse(DisclosureScoreCriteria.of(kind).passed(one))
        }
    }

    @Test
    fun entryCandidatesNeedThreeHundredAPositiveMeanA975LowerBoundAboveZeroAndBothHalvesPositive() {
        for (kind in listOf(DisclosureSignalKind.SHAREHOLDER_RETURN, DisclosureSignalKind.SUPPLY_CONTRACT)) {
            val c = DisclosureScoreCriteria.of(kind)
            val good = summaryOf(sample(days = 100, perDay = 3, mean = "0.5"), 100)
            assertEquals(300, good.signals)
            assertTrue(c.passed(good), "$kind")
            assertEquals(listOf("signals", "mean", "ci", "halves"), c.checks(good).keys.toList())

            val few = summaryOf(sample(days = 100, perDay = 3, mean = "0.5").drop(1), 100)
            assertEquals(mapOf("signals" to false, "mean" to true, "ci" to true, "halves" to true), c.checks(few))

            val laterHalfNegative = summaryOf(sample(days = 100, perDay = 3, mean = "0.5", firstShift = "0.7"), 100)
            assertTrue(laterHalfNegative.ci975LowerPct!! > BigDecimal.ZERO)
            assertEquals(false, c.checks(laterHalfNegative)["halves"])
            assertFalse(c.passed(laterHalfNegative))

            assertFalse(c.passed(summaryOf(sample(days = 100, perDay = 3, mean = "-0.5"), 100)))
        }
    }

    @Test
    fun anEntryCandidateWhose95LowerBoundIsAboveZeroButWhose975IsNotFails() {
        // 날짜 평균 1.05 ± 5, 100일: 95% 하한은 0보다 크고 97.5% 하한은 0보다 작다(본페로니).
        val s = summaryOf(sample(days = 100, perDay = 3, mean = "1.05", spread = "5"), 100)
        assertTrue(s.ci95LowerPct!! > BigDecimal.ZERO)
        assertTrue(s.ci975LowerPct!! < BigDecimal.ZERO)
        val c = DisclosureScoreCriteria.of(DisclosureSignalKind.SUPPLY_CONTRACT)
        assertEquals(false, c.checks(s)["ci"])
        assertFalse(c.passed(s))
    }

    @Test
    fun dilutionAsAGateNeedsThirtyANegativeMeanAndA95UpperBoundBelowZero() {
        val c = DisclosureScoreCriteria.of(DisclosureSignalKind.DILUTION)
        val bad = summaryOf(sample(days = 30, perDay = 1, mean = "-1"), 30)
        assertEquals(30, bad.signals)
        assertTrue(c.passed(bad))
        assertEquals(listOf("signals", "mean", "ci"), c.checks(bad).keys.toList())

        assertFalse(c.passed(summaryOf(sample(days = 29, perDay = 1, mean = "-1"), 29)), "29 signals")
        assertFalse(c.passed(summaryOf(sample(days = 30, perDay = 1, mean = "1"), 30)), "a positive mean")
        val wide = summaryOf(sample(days = 30, perDay = 1, mean = "-1", spread = "5"), 30)
        assertTrue(wide.meanExcessOverMembersPct!! < BigDecimal.ZERO)
        assertTrue(wide.ci95UpperPct!! >= BigDecimal.ZERO)
        assertFalse(c.passed(wide))

        val firstHalfPositive = summaryOf(sample(days = 30, perDay = 1, mean = "-1", firstShift = "1.5"), 30)
        assertTrue(firstHalfPositive.firstHalfMeanPct!! > BigDecimal.ZERO)
        assertTrue(c.passed(firstHalfPositive), "halves are not part of the gate criteria")
    }
}
