package com.traid.insight.command.domain.service

import com.traid.insight.command.domain.vo.ImpactDirection
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThemeMetricsTest {
    @Test
    fun growthNullWhenNoPriorArticles() {
        assertNull(ThemeMetrics.growth(5, 0))
    }

    @Test
    fun growthIsRelativeChange() {
        assertEquals(0, BigDecimal.ONE.compareTo(ThemeMetrics.growth(14, 7)))
        assertEquals(0, BigDecimal("-0.5").compareTo(ThemeMetrics.growth(2, 4)))
    }

    @Test
    fun positiveRatioOverAllNonWithheld() {
        val d = listOf(ImpactDirection.POSITIVE, ImpactDirection.NEUTRAL, ImpactDirection.NEGATIVE, ImpactDirection.POSITIVE)
        assertEquals(0, BigDecimal("0.5").compareTo(ThemeMetrics.positiveRatio(d)))
        assertNull(ThemeMetrics.positiveRatio(emptyList()))
        assertEquals(0, ThemeMetrics.positiveRatio(listOf(ImpactDirection.NEGATIVE))!!.signum())
    }
}
