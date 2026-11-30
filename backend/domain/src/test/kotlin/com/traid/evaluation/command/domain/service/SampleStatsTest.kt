package com.traid.evaluation.command.domain.service

import com.traid.evaluation.command.domain.vo.SampleSummary
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SampleStatsTest {
    private fun bd(s: String) = BigDecimal(s)

    @Test
    fun emptyAndSingleSamples() {
        assertEquals(SampleSummary(0, null, null), SampleStats.summarize(emptyList()))
        val one = SampleStats.summarize(listOf(bd("0.01")))
        assertEquals(1, one.n)
        assertEquals(0, bd("0.01").compareTo(one.mean))
        assertNull(one.ci95Lower)
    }

    @Test
    fun meanAndTheLowerBoundOfTheNinetyFivePercentInterval() {
        val s = SampleStats.summarize(listOf(bd("0.01"), bd("0.03")))
        assertEquals(0, bd("0.02").compareTo(s.mean))
        // 표준편차 = 0.0141421, 표준오차 = 0.01, 하한 = 0.02 - 1.96 x 0.01 = 0.0004
        assertEquals(0, bd("0.0004").compareTo(s.ci95Lower!!.setScale(4, java.math.RoundingMode.HALF_UP)))
    }

    @Test
    fun aWideSpreadPutsTheLowerBoundBelowZeroEvenWithAPositiveMean() {
        val s = SampleStats.summarize(listOf(bd("0.10"), bd("-0.08"), bd("0.09"), bd("-0.07")))
        assertTrue(s.mean!!.signum() > 0)
        assertTrue(s.ci95Lower!!.signum() < 0)
    }

    @Test
    fun costsAreSubtractedPerMarketAsPercent() {
        assertEquals(0, bd("0.017").compareTo(SampleStats.netOfCost(bd("0.020"), bd("0.3"))))
        assertEquals(0, bd("0.015").compareTo(SampleStats.netOfCost(bd("0.020"), bd("0.5"))))
    }
}
