package com.traid.judgment.command.domain

import java.math.BigDecimal
import java.math.RoundingMode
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
        // 기준값과 판단 보류 여부는 함께 있거나 함께 없다(옛 행). 불러올 때 확률과 기준값의 비교는 다시 확인하지 않는다.
        require((threshold == null) == (withheld == null)) { "threshold and withheld must both be set or both be null" }
    }

    /**
     * 확률이 기준값보다 낮으면 판단 보류. 기준값과 같으면 보류가 아니다.
     * 판정할 때 정해 저장한 값([withheld])이 있으면 그것을 따르고, 옛 행(null)만 지금의 기준값으로 계산한다.
     */
    fun isWithheld(policy: ThresholdPolicy): Boolean = withheld ?: (probability.compareTo(policy.thresholdFor(modelId)) < 0)

    /**
     * 판정을 저장하는 순간에 쓸 기준값과 보류 여부를 정해서 붙인다. 한 번만 정한다.
     * 확률은 저장되는 자릿수(numeric(10,8))로 먼저 반올림한다. 저장된 값과 비교한 값이 같아야 하기 때문이다.
     */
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
        /** 판정 표의 확률·기준값 열 자릿수. */
        const val STORED_SCALE = 8

        fun BigDecimal.atStoredScale(): BigDecimal = if (scale() > STORED_SCALE) setScale(STORED_SCALE, RoundingMode.HALF_UP) else this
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
