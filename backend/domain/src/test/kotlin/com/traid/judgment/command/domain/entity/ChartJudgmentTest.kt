package com.traid.judgment.command.domain.entity

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.vo.ChartDirection
import com.traid.judgment.command.domain.vo.ThresholdPolicy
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

    @Test
    fun theDecisionIsStoredAtJudgmentTimeAndWinsOverALaterPolicy() {
        val decided = judgment("0.65").decidedWith(ThresholdPolicy(BigDecimal("0.7")))
        assertTrue(decided.withheld == true)
        assertTrue(decided.isWithheld(ThresholdPolicy(BigDecimal("0.1")))) // 나중에 기준값을 낮춰도 그때의 결정이다
        assertFailsWith<IllegalStateException> { decided.decidedWith(ThresholdPolicy(BigDecimal("0.1"))) }
        assertFailsWith<IllegalArgumentException> { judgment("0.9").copy(threshold = BigDecimal("0.6")) }
    }
}
