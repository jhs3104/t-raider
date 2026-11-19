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
    /** 판정할 때 실제로 적용한 기준값. 이 필드가 생기기 전의 행은 null이다. */
    val threshold: BigDecimal? = null,
    /** 판정할 때 정한 판단 보류 여부(확률 < 기준값). 이 필드가 생기기 전의 행은 null이다. */
    val withheld: Boolean? = null,
) {
    init {
        require(probability >= BigDecimal.ZERO && probability <= BigDecimal.ONE) { "probability out of [0,1]" }
    }

    /**
     * 확률이 기준값보다 낮으면 판단 보류. 기준값과 같으면 보류가 아니다.
     * 판정할 때 정해 저장한 값([withheld])이 있으면 그것을 따르고, 옛 행(null)만 지금의 기준값으로 계산한다.
     */
    fun isWithheld(policy: ThresholdPolicy): Boolean = withheld ?: (probability.compareTo(policy.thresholdFor(modelId)) < 0)

    /** 판정을 저장하는 순간에 쓸 기준값과 보류 여부를 정해서 붙인다. */
    fun decidedWith(policy: ThresholdPolicy): Judgment {
        val applied = policy.thresholdFor(modelId)
        return copy(threshold = applied, withheld = probability.compareTo(applied) < 0)
    }
}

object LatePolicy {
    /** 발행 후 lateAfter를 초과했을 때만 true. */
    fun isLate(
        publishedAt: Instant,
        judgedAt: Instant,
        lateAfter: Duration,
    ): Boolean = Duration.between(publishedAt, judgedAt) > lateAfter
}
