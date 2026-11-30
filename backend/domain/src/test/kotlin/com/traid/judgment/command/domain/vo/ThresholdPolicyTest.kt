package com.traid.judgment.command.domain.vo

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class ThresholdPolicyTest {
    @Test
    fun perModelOverridesDefault() {
        val p = ThresholdPolicy(BigDecimal("0.6"), mapOf("a" to BigDecimal("0.8")))
        assertEquals(0, BigDecimal("0.8").compareTo(p.thresholdFor("a")))
        assertEquals(0, BigDecimal("0.6").compareTo(p.thresholdFor("b")))
    }
}
