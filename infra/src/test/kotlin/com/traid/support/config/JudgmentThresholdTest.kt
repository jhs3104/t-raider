package com.traid.support.config

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals

class JudgmentThresholdTest {
    private val judgment =
        TraidProperties.Judgment(
            threshold = BigDecimal("0.6"),
            models =
                mapOf(
                    "jev" to TraidProperties.ModelProps(threshold = BigDecimal("0.7")),
                    "ollama" to TraidProperties.ModelProps(type = "ollama", threshold = BigDecimal("0.75")),
                    "kev" to TraidProperties.ModelProps(),
                ),
        )

    @Test
    fun perModelThresholdsWinAndOthersFallBackToTheDefault() {
        assertEquals(BigDecimal("0.7"), judgment.thresholdFor("jev"))
        assertEquals(BigDecimal("0.75"), judgment.thresholdFor("ollama:qwen3:30b"))
        assertEquals(BigDecimal("0.6"), judgment.thresholdFor("kev")) // 설정에 기준값이 없다
        assertEquals(BigDecimal("0.6"), judgment.thresholdFor("unknown"))
    }
}
