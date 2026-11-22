package com.traid.judgment.command.domain

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 차트 판정이 내놓는 앞으로 5거래일의 방향. */
enum class ChartDirection(
    val label: String,
) {
    UP("상승"),
    DOWN("하락"),
    NEUTRAL("중립"),
}

/**
 * 차트 판정: 계산한 차트 선과 숫자를 보고 모델이 방향을 해석한 결과. 저장하면 고치지 않는다.
 * inputSnapshot은 모델에 준 입력(JSON)을 그대로 남긴 것이다.
 */
data class ChartJudgment(
    val id: UUID,
    val symbol: Symbol,
    val market: Market,
    val exchange: Exchange?,
    val interval: String,
    /** 입력에 쓴 마지막 일봉의 날짜. */
    val asOfBar: LocalDate,
    val modelId: String,
    val promptVersion: String,
    val direction: ChartDirection,
    val probability: BigDecimal,
    val reasons: List<String>,
    val keyLevel: Double?,
    val inputSnapshot: String,
    val judgedAt: Instant,
    /** 판정할 때 실제로 적용한 기준값. 이 필드가 생기기 전의 행은 null이다. */
    val threshold: BigDecimal? = null,
    /** 판정할 때 정한 판단 보류 여부. 이 필드가 생기기 전의 행은 null이다. */
    val withheld: Boolean? = null,
) {
    init {
        require(probability >= BigDecimal.ZERO && probability <= BigDecimal.ONE) { "probability out of [0,1]" }
        require((threshold == null) == (withheld == null)) { "threshold and withheld must both be set or both be null" }
    }

    /**
     * 확률이 기준값보다 낮으면 판단 보류. 기준값과 같으면 보류가 아니다.
     * 판정할 때 정해 저장한 값이 있으면 그것을 따르고, 옛 행(null)만 지금의 기준값으로 계산한다.
     */
    fun isWithheld(policy: ThresholdPolicy): Boolean = withheld ?: (probability.compareTo(policy.thresholdFor(modelId)) < 0)

    /** 저장하는 순간에 쓸 기준값과 보류 여부를 정해서 붙인다. 한 번만 정한다. 확률은 저장 자릿수(numeric(5,4))로 먼저 반올림한다. */
    fun decidedWith(policy: ThresholdPolicy): ChartJudgment {
        check(threshold == null && withheld == null) { "chart judgment $id is already decided; a stored decision is never changed" }
        val applied = policy.thresholdFor(modelId)
        val stored = if (probability.scale() > STORED_SCALE) probability.setScale(STORED_SCALE, RoundingMode.HALF_UP) else probability
        return copy(probability = stored, threshold = applied, withheld = stored.compareTo(applied) < 0)
    }

    private companion object {
        /** chart_judgment.probability의 자릿수. */
        const val STORED_SCALE = 4
    }
}

interface ChartJudgmentRepository {
    /** (종목, 기준 봉, 모델, 프롬프트 버전)이 이미 있으면 저장하지 않고 false. */
    fun saveIfAbsent(judgment: ChartJudgment): Boolean

    fun find(
        symbol: Symbol,
        asOfBar: LocalDate,
        modelId: String,
        promptVersion: String,
    ): ChartJudgment?
}
