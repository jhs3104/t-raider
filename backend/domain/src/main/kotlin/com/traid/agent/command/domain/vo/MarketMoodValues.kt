package com.traid.agent.command.domain.vo

import java.math.BigDecimal
import java.time.Instant

/** UNKNOWN은 지표가 모자라 숫자 점수를 만들 수 없을 때다. */
enum class MoodState(
    val wire: String,
) {
    RISK_ON("risk_on"),
    NEUTRAL("neutral"),
    RISK_OFF("risk_off"),
    UNKNOWN("unknown"),
    ;

    companion object {
        fun fromWire(s: String?): MoodState? = entries.firstOrNull { it.wire == s }
    }
}

data class IndicatorPoint(
    val indicatorId: String,
    val observedAt: Instant,
    val value: BigDecimal,
    val changeRate: BigDecimal?,
)

data class MoodReadings(
    val nasdaq: IndicatorPoint?,
    val lastUsCloseAt: Instant,
    val nightFutures: IndicatorPoint? = null,
    /** 직전 국내 거래일 18:00(서울)부터 당일 07:00까지. 국내 분위기만 쓴다. */
    val nightWindow: Pair<Instant, Instant>? = null,
    val vix: IndicatorPoint?,
    val usdKrwNow: IndicatorPoint? = null,
    val usdKrwDayAgo: IndicatorPoint? = null,
)

data class MoodComponent(
    val name: String,
    val indicatorId: String,
    val value: Double?,
    val normalized: Double?,
    val weight: Double,
    val observedAt: Instant?,
    val used: Boolean,
    val note: String?,
    val observations: List<IndicatorPoint>,
) {
    fun payload(): Map<String, Any?> =
        mapOf(
            "name" to name,
            "indicatorId" to indicatorId,
            "value" to value,
            "normalized" to normalized,
            "weight" to weight,
            "observedAt" to observedAt,
            "used" to used,
            "note" to note,
        )
}

/** 쓸 수 있는 가중치 합이 0.6 미만이면 score는 null이다. */
data class NumericMood(
    val score: Double?,
    val availableWeight: Double,
    val components: List<MoodComponent>,
)

data class MoodLlmReading(
    val direction: MoodState,
    val probability: BigDecimal,
    val drivers: List<String>,
    val reasons: List<String>,
) {
    init {
        require(direction != MoodState.UNKNOWN) { "llm direction" }
    }

    fun payload(): Map<String, Any?> =
        mapOf("direction" to direction.wire, "probability" to probability, "drivers" to drivers, "reasons" to reasons)

    companion object {
        fun from(valid: Validation.Valid): MoodLlmReading {
            val v = valid.values
            return MoodLlmReading(
                MoodState.fromWire(v["direction"] as String)!!,
                v["probability"] as BigDecimal,
                (v["drivers"] as List<*>).map { it as String },
                (v["reasons"] as List<*>).map { it as String },
            )
        }
    }
}

data class MoodResult(
    val state: MoodState,
    val probability: BigDecimal,
    val numericScore: Double?,
    val numericState: MoodState,
    val llmState: MoodState?,
    val combinedScore: Double?,
    val llmScore: Double,
)
