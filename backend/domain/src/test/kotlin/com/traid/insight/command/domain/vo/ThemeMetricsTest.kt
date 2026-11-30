package com.traid.insight.command.domain.vo

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThemeMetricsTest {
    private fun metrics(
        last7: Int = 0,
        prior7: Int = 0,
        directions: List<ImpactDirection> = emptyList(),
    ) = ThemeMetrics(last7, prior7, directions)

    @Test
    fun growthNullWhenNoPriorArticles() {
        assertNull(metrics(last7 = 5, prior7 = 0).growth)
    }

    @Test
    fun growthIsRelativeChange() {
        assertEquals(0, BigDecimal.ONE.compareTo(metrics(last7 = 14, prior7 = 7).growth))
        assertEquals(0, BigDecimal("-0.5").compareTo(metrics(last7 = 2, prior7 = 4).growth))
    }

    @Test
    fun positiveRatioOverAllNonWithheld() {
        val d = listOf(ImpactDirection.POSITIVE, ImpactDirection.NEUTRAL, ImpactDirection.NEGATIVE, ImpactDirection.POSITIVE)
        assertEquals(0, BigDecimal("0.5").compareTo(metrics(directions = d).positiveRatio))
        assertNull(metrics().positiveRatio)
        assertEquals(0, metrics(directions = listOf(ImpactDirection.NEGATIVE)).positiveRatio!!.signum())
    }
}
