package com.traid.judgment.command.domain.entity

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.vo.ChartDirection
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 저장하면 고치지 않는다. inputSnapshot은 모델에 준 입력을 그대로 남긴 것이다. */
data class ChartJudgment(
    val id: UUID,
    val symbol: Symbol,
    val market: Market,
    val exchange: Exchange?,
    val interval: String,
    val asOfBar: LocalDate,
    val modelId: String,
    val promptVersion: String,
    val direction: ChartDirection,
    val probability: BigDecimal,
    val reasons: List<String>,
    val keyLevel: Double?,
    val inputSnapshot: String,
    val judgedAt: Instant,
    val threshold: BigDecimal? = null,
    val withheld: Boolean? = null,
) {
    init {
        require(probability >= BigDecimal.ZERO && probability <= BigDecimal.ONE) { "probability out of [0,1]" }
        require((threshold == null) == (withheld == null)) { "threshold and withheld must both be set or both be null" }
    }

    /** 판정할 때 저장한 값이 있으면 그것을 따르고, 옛 행(null)만 지금의 기준값으로 계산한다. */
    fun isWithheld(policy: ThresholdPolicy): Boolean = withheld ?: (probability.compareTo(policy.thresholdFor(modelId)) < 0)

    /** 저장하는 순간 한 번만 정한다. 확률은 저장 자릿수(numeric(5,4))로 먼저 반올림한다. */
    fun decidedWith(policy: ThresholdPolicy): ChartJudgment {
        check(threshold == null && withheld == null) { "chart judgment $id is already decided; a stored decision is never changed" }
        val applied = policy.thresholdFor(modelId)
        val stored = if (probability.scale() > STORED_SCALE) probability.setScale(STORED_SCALE, RoundingMode.HALF_UP) else probability
        return copy(probability = stored, threshold = applied, withheld = stored.compareTo(applied) < 0)
    }

    private companion object {
        const val STORED_SCALE = 4
    }
}
