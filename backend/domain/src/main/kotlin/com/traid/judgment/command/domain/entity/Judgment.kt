package com.traid.judgment.command.domain.entity

import com.traid.judgment.command.domain.vo.JudgmentTarget
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.command.domain.vo.Verdict
import java.math.BigDecimal
import java.math.RoundingMode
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
    val threshold: BigDecimal? = null,
    val withheld: Boolean? = null,
) {
    init {
        require(probability >= BigDecimal.ZERO && probability <= BigDecimal.ONE) { "probability out of [0,1]" }
        // 기준값과 판단 보류 여부는 함께 있거나 함께 없다(옛 행).
        require((threshold == null) == (withheld == null)) { "threshold and withheld must both be set or both be null" }
    }

    /** 판정할 때 저장한 값이 있으면 그것을 따르고, 옛 행(null)만 지금의 기준값으로 계산한다. */
    fun isWithheld(policy: ThresholdPolicy): Boolean = withheld ?: (probability.compareTo(policy.thresholdFor(modelId)) < 0)

    /** 저장하는 순간 한 번만 정한다. 확률은 저장 자릿수(numeric(10,8))로 먼저 반올림한다. 저장된 값과 비교한 값이 같아야 하기 때문이다. */
    fun decidedWith(policy: ThresholdPolicy): Judgment {
        check(threshold == null && withheld == null) { "judgment $id is already decided; a stored decision is never changed" }
        val applied = policy.thresholdFor(modelId).atStoredScale()
        val stored = probability.atStoredScale()
        return copy(
            probability = stored,
            probabilities = probabilities.mapValues { it.value.atStoredScale() },
            threshold = applied,
            withheld = stored.compareTo(applied) < 0,
        )
    }

    private companion object {
        const val STORED_SCALE = 8

        fun BigDecimal.atStoredScale(): BigDecimal = if (scale() > STORED_SCALE) setScale(STORED_SCALE, RoundingMode.HALF_UP) else this
    }
}
