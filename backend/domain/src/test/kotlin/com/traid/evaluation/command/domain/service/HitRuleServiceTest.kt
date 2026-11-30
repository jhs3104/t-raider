package com.traid.evaluation.command.domain.service

import com.traid.common.Returns
import com.traid.evaluation.command.domain.vo.Direction
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HitRuleServiceTest {
    @Test
    fun excessSubtractsBenchmark() {
        val stock = Returns.simple(BigDecimal("100"), BigDecimal("103"))!!
        val bench = Returns.simple(BigDecimal("100"), BigDecimal("101"))!!
        assertEquals(0, BigDecimal("0.03").compareTo(stock))
        val excess = stock.subtract(bench)
        assertEquals(0, BigDecimal("0.02").compareTo(excess))
        assertTrue(HitRuleService.hit(Direction.POSITIVE, excess))
        assertFalse(HitRuleService.hit(Direction.NEGATIVE, excess))
    }

    @Test
    fun negativeNeedsNegativeExcess() {
        assertTrue(HitRuleService.hit(Direction.NEGATIVE, BigDecimal("-0.001")))
        assertFalse(HitRuleService.hit(Direction.NEGATIVE, BigDecimal.ZERO))
        assertFalse(HitRuleService.hit(Direction.POSITIVE, BigDecimal.ZERO))
    }

    @Test
    fun neutralHitWithinOnePercent() {
        assertTrue(HitRuleService.hit(Direction.NEUTRAL, BigDecimal("0.0100")))
        assertTrue(HitRuleService.hit(Direction.NEUTRAL, BigDecimal("-0.01")))
        assertFalse(HitRuleService.hit(Direction.NEUTRAL, BigDecimal("0.0101")))
        assertFalse(HitRuleService.hit(Direction.NEUTRAL, BigDecimal("-0.02")))
    }

    @Test
    fun noReturnWithoutBaseOrEnd() {
        assertNull(Returns.simple(null, BigDecimal.ONE))
        assertNull(Returns.simple(BigDecimal.ONE, null))
        assertNull(Returns.simple(BigDecimal.ZERO, BigDecimal.ONE))
    }
}
