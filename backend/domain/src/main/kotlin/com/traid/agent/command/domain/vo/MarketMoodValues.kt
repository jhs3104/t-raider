package com.traid.agent.command.domain.vo

import java.math.BigDecimal
import java.time.Instant

/** 시장 분위기 (용어집). [UNKNOWN]은 지표가 모자라 숫자 점수를 만들 수 없을 때다. */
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

/** 지표 이력 한 점(시장 컨텍스트의 조회에서 옮긴 값). [changeRate]는 소수 비율이다. */
data class IndicatorPoint(
    val indicatorId: String,
    val observedAt: Instant,
    val value: BigDecimal,
    val changeRate: BigDecimal?,
)

/** 분위기 점수의 입력: 지표 점과, 그 점이 쓸 수 있는지 판단할 시각들(거래일 판단은 응용이 해서 넘긴다). */
data class MoodReadings(
    val nasdaq: IndicatorPoint?,
    /** 마지막으로 끝난 미국 정규장의 마감 시각. */
    val lastUsCloseAt: Instant,
    val nightFutures: IndicatorPoint? = null,
    /** 직전 국내 거래일 18:00(서울)부터 당일 07:00까지. 국내 분위기만. */
    val nightWindow: Pair<Instant, Instant>? = null,
    val vix: IndicatorPoint?,
    val usdKrwNow: IndicatorPoint? = null,
    val usdKrwDayAgo: IndicatorPoint? = null,
)

/** 성분 하나의 기록(payload의 `components`). */
data class MoodComponent(
    val name: String,
    val indicatorId: String,
    val value: Double?,
    val normalized: Double?,
    val weight: Double,
    val observedAt: Instant?,
    val used: Boolean,
    /** 쓰지 않은 이유(표시용, 코드가 정한 짧은 말). */
    val note: String?,
    /** 이 성분이 기댄 지표 관측(입력 링크). */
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

/** 숫자 점수 S의 결과. [score]는 쓸 수 있는 가중치 합 [availableWeight]가 0.6 미만이면 null이다. */
data class NumericMood(
    val score: Double?,
    val availableWeight: Double,
    val components: List<MoodComponent>,
)

/** LLM 부분(`mood-v1`)의 검증된 출력. [reasons]는 표시용이다. */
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

/** 분위기 계산 결과. [numericState]는 S에, [llmState]는 L에 같은 문턱을 건 상태다(LLM이 없으면 null). */
data class MoodResult(
    val state: MoodState,
    val probability: BigDecimal,
    val numericScore: Double?,
    val numericState: MoodState,
    val llmState: MoodState?,
    val combinedScore: Double?,
    val llmScore: Double,
)
