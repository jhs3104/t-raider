package com.traid.judgment.command.domain

import com.traid.common.Market
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals

class JudgmentThresholdRecordTest {
    private fun judgment(probability: String) =
        Judgment(
            UUID.randomUUID(),
            UUID.randomUUID(),
            JudgmentTarget.MarketWide(Market.KR),
            "jev",
            "v1",
            Verdict.POSITIVE,
            BigDecimal(probability),
            emptyMap(),
            null,
            Instant.EPOCH,
            Instant.EPOCH,
            late = false,
            backfill = false,
        )

    private val policy = ThresholdPolicy(BigDecimal("0.6"), mapOf("jev" to BigDecimal("0.7")))

    @Test
    fun deciding_records_the_threshold_actually_applied_and_the_withheld_result() {
        val held = judgment("0.65").decidedWith(policy)
        assertEquals(0, BigDecimal("0.7").compareTo(held.threshold))
        assertEquals(true, held.withheld)
        assertEquals(false, judgment("0.70").decidedWith(policy).withheld) // 기준값과 같으면 보류가 아니다
    }

    @Test
    fun a_stored_decision_wins_over_a_later_policy_and_old_rows_use_the_policy() {
        val stored = judgment("0.65").copy(threshold = BigDecimal("0.5"), withheld = false)
        assertEquals(false, stored.isWithheld(policy))
        assertEquals(true, judgment("0.65").isWithheld(policy)) // 옛 행: 지금 정책으로 계산
    }
}
