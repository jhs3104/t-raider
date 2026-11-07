package com.traid.judgment.command.domain

import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** 저장한 판정은 고치지 않는다. 다시 판정하면 새 기록을 남긴다. */
data class Judgment(
    val id: UUID,
    val articleId: UUID,
    val target: JudgmentTarget,
    val modelId: String,
    val promptVersion: String,
    val verdict: Verdict,
    val probability: BigDecimal,
    val probabilities: Map<Verdict, BigDecimal>,
    val reason: String?,
    val publishedAt: Instant,
    val judgedAt: Instant,
    val late: Boolean,
    val backfill: Boolean,
) {
    init {
        require(probability >= BigDecimal.ZERO && probability <= BigDecimal.ONE) { "probability out of [0,1]" }
    }

    /** 확률이 기준값보다 낮으면 판단 보류. 기준값과 같으면 보류가 아니다. */
    fun isWithheld(policy: ThresholdPolicy): Boolean = probability.compareTo(policy.thresholdFor(modelId)) < 0
}

object LatePolicy {
    /** 발행 후 lateAfter를 초과했을 때만 true. */
    fun isLate(
        publishedAt: Instant,
        judgedAt: Instant,
        lateAfter: Duration,
    ): Boolean = Duration.between(publishedAt, judgedAt) > lateAfter
}
