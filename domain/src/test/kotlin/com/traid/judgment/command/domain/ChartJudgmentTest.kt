package com.traid.judgment.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChartJudgmentTest {
    private fun judgment(p: String) =
        ChartJudgment(
            UUID.randomUUID(),
            Symbol("005930"),
            Market.KR,
            null,
            "1d",
            LocalDate.parse("2026-11-09"),
            "ollama:qwen3:8b",
            "chart-v1",
            ChartDirection.UP,
            BigDecimal(p),
            listOf("근거"),
            null,
            "{}",
            Instant.parse("2026-11-09T08:00:00Z"),
        )

    @Test
    fun belowThresholdIsWithheld() {
        val policy = ThresholdPolicy(BigDecimal("0.6"))
        assertTrue(judgment("0.59").isWithheld(policy))
        assertFalse(judgment("0.6").isWithheld(policy))
        assertFalse(judgment("0.9").isWithheld(policy))
    }

    @Test
    fun usesPerModelThreshold() {
        val policy = ThresholdPolicy(BigDecimal("0.6"), mapOf("ollama:qwen3:8b" to BigDecimal("0.8")))
        assertTrue(judgment("0.7").isWithheld(policy))
    }

    @Test
    fun probabilityMustBeBetweenZeroAndOne() {
        assertFailsWith<IllegalArgumentException> { judgment("1.2") }
    }
}
