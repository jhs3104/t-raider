package com.traid.judgment.command.domain.entity

import com.traid.common.Market
import com.traid.judgment.command.domain.vo.JudgmentTarget
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.command.domain.vo.Verdict
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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

    @Test
    fun the_decision_is_both_fields_or_neither() {
        assertFailsWith<IllegalArgumentException> { judgment("0.9").copy(threshold = BigDecimal("0.6")) }
        assertFailsWith<IllegalArgumentException> { judgment("0.9").copy(withheld = false) }
    }

    @Test
    fun a_judgment_is_decided_only_once() {
        val decided = judgment("0.9").decidedWith(policy)
        assertFailsWith<IllegalStateException> { decided.decidedWith(ThresholdPolicy(BigDecimal("0.1"))) }
    }

    @Test
    fun the_probability_is_rounded_to_the_stored_scale_before_comparing() {
        // 파서가 반올림하지 않은 값. 저장되는 numeric(10,8)로는 0.70000000이라서 기준값과 같다.
        val decided = judgment("0.699999999999").decidedWith(policy)
        assertEquals(false, decided.withheld)
        assertEquals(0, BigDecimal("0.7").compareTo(decided.probability))
        assertEquals(true, judgment("0.699999994").decidedWith(policy).withheld)
    }
}
