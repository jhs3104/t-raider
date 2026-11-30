package com.traid.judgment.command.domain.entity

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.service.LatePolicyService
import com.traid.judgment.command.domain.vo.JudgmentTarget
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.command.domain.vo.Verdict
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.UUID

class JudgmentTest {
    private val now = Instant.parse("2026-11-07T00:00:00Z")

    private fun judgment(probability: String) =
        Judgment(
            id = UUID.randomUUID(),
            articleId = UUID.randomUUID(),
            target = JudgmentTarget.Stock(Symbol("005930"), Market.KR),
            modelId = "jev",
            promptVersion = "v1",
            verdict = Verdict.POSITIVE,
            probability = BigDecimal(probability),
            probabilities = mapOf(Verdict.POSITIVE to BigDecimal(probability)),
            reason = null,
            publishedAt = now,
            judgedAt = now,
            late = false,
            backfill = false,
        )

    @Test
    fun withheldWhenProbabilityBelowModelThreshold() {
        val policy = ThresholdPolicy(BigDecimal("0.6"), mapOf("strict" to BigDecimal("0.7")))
        assertTrue(judgment("0.59").isWithheld(policy))
        assertFalse(judgment("0.6").isWithheld(policy))
        assertFalse(judgment("0.60").isWithheld(policy))
        val strict = judgment("0.65").copy(modelId = "strict")
        assertTrue(strict.isWithheld(policy))
    }

    @Test
    fun lateOnlyWhenOverSixHours() {
        val six = Duration.ofHours(6)
        assertFalse(LatePolicyService.isLate(now, now.plus(six), six))
        assertTrue(LatePolicyService.isLate(now, now.plus(six).plusSeconds(1), six))
    }
}
