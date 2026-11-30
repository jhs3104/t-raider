package com.traid.evaluation.command.domain.service

import com.traid.evaluation.command.domain.vo.ChartCall
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChartHitRuleTest {
    private fun ex(s: String) = BigDecimal(s)

    @Test
    fun upNeedsExcessAboveBand() {
        assertTrue(ChartHitRule.hit(ChartCall.UP, ex("0.0101")))
        assertFalse(ChartHitRule.hit(ChartCall.UP, ex("0.01")))
        assertFalse(ChartHitRule.hit(ChartCall.UP, ex("0.004")))
    }

    @Test
    fun downNeedsExcessBelowMinusBand() {
        assertTrue(ChartHitRule.hit(ChartCall.DOWN, ex("-0.0101")))
        assertFalse(ChartHitRule.hit(ChartCall.DOWN, ex("-0.01")))
        assertFalse(ChartHitRule.hit(ChartCall.DOWN, ex("0.05")))
    }

    @Test
    fun neutralNeedsExcessInsideBand() {
        assertTrue(ChartHitRule.hit(ChartCall.NEUTRAL, ex("0.01")))
        assertTrue(ChartHitRule.hit(ChartCall.NEUTRAL, ex("-0.01")))
        assertTrue(ChartHitRule.hit(ChartCall.NEUTRAL, ex("0")))
        assertFalse(ChartHitRule.hit(ChartCall.NEUTRAL, ex("0.0101")))
        assertFalse(ChartHitRule.hit(ChartCall.NEUTRAL, ex("-0.02")))
    }
}
