package com.traid.agent.command.domain.vo

import java.math.BigDecimal

/** 버린 출력의 이유 (ADR-0021 3절 `agent_rejection.reason`). [wire]가 표에 남는 값이다. */
enum class RejectionReason(
    val wire: String,
) {
    UNREACHABLE("unreachable"),
    TIMEOUT("timeout"),
    NOT_JSON("not_json"),
    SCHEMA_INVALID("schema_invalid"),
    ENUM_UNKNOWN("enum_unknown"),
    OUT_OF_RANGE("out_of_range"),
    TOO_LONG("too_long"),
    SAVE_FAILED("save_failed"),
    ;

    companion object {
        fun fromWire(s: String): RejectionReason? = entries.firstOrNull { it.wire == s }
    }
}

/** 고정 출력 스키마의 필드 하나. 스키마에 쓰는 모양은 ADR-0021 5절 그대로다. */
sealed interface FieldSpec {
    fun jsonSchema(): Map<String, Any>

    data class EnumValue(
        val values: List<String>,
    ) : FieldSpec {
        override fun jsonSchema(): Map<String, Any> = mapOf("enum" to values)
    }

    data class NumberRange(
        val min: BigDecimal,
        val max: BigDecimal,
    ) : FieldSpec {
        // 정수 경계(0, 1)는 지금까지처럼 정수로 쓴다(고정한 프롬프트 지문이 바뀌지 않게). 소수 경계(-0.3, 0.1)만 소수로 쓴다.
        override fun jsonSchema(): Map<String, Any> = mapOf("type" to "number", "minimum" to bound(min), "maximum" to bound(max))

        private fun bound(b: BigDecimal): Any = if (b.stripTrailingZeros().scale() <= 0) b.toInt() else b
    }

    data class EnumArray(
        val values: List<String>,
        val minItems: Int?,
        val maxItems: Int,
        val unique: Boolean,
    ) : FieldSpec {
        override fun jsonSchema(): Map<String, Any> =
            buildMap {
                put("type", "array")
                put("items", mapOf("enum" to this@EnumArray.values))
                minItems?.let { put("minItems", it) }
                put("maxItems", maxItems)
                if (unique) put("uniqueItems", true)
            }
    }

    /**
     * 켜고 끄는 칸 묶음(ADR-0022 2절의 `basis`). 모든 칸이 있어야 하고 켜진 칸 수가 [minTrue]..[maxTrue]다.
     * 배열과 달리 같은 값을 두 번 쓸 수 없다.
     */
    data class FlagObject(
        val names: List<String>,
        val minTrue: Int,
        val maxTrue: Int,
    ) : FieldSpec {
        override fun jsonSchema(): Map<String, Any> =
            mapOf(
                "type" to "object",
                "properties" to names.associateWith { mapOf("type" to "boolean") },
                "required" to names,
                "additionalProperties" to false,
            )
    }

    data class TextArray(
        val maxLength: Int,
        val maxItems: Int,
    ) : FieldSpec {
        override fun jsonSchema(): Map<String, Any> =
            mapOf("type" to "array", "items" to mapOf("type" to "string", "maxLength" to maxLength), "maxItems" to maxItems)
    }
}

/** 검증 결과. 통과하면 값을 그대로 돌려주고, 아니면 이유와 짧은 설명(필드 이름만, 값은 싣지 않는다)을 돌려준다. */
sealed interface Validation {
    data class Valid(
        val values: Map<String, Any?>,
    ) : Validation

    data class Invalid(
        val reason: RejectionReason,
        val detail: String,
    ) : Validation
}

/**
 * 에이전트의 고정 출력 스키마 (ADR-0021 5절). Ollama `format`에 그대로 거는 JSON Schema를 만들고([format]),
 * 받은 출력을 같은 규칙으로 다시 검사한다([validate]). Ollama가 어디까지 강제하는지 모르므로(확인 필요) 이 검사가 기준이다.
 * 검사 순서: JSON으로 읽힘 → 필수 필드 → enum 값 → 숫자 범위 → 배열 길이와 글자 수. 하나라도 어긋나면 버린다. 고쳐서 살리지 않는다.
 */
class OutputSchema(
    val fields: LinkedHashMap<String, FieldSpec>,
) {
    fun format(): Map<String, Any> =
        mapOf(
            "type" to "object",
            "properties" to fields.mapValues { it.value.jsonSchema() },
            "required" to fields.keys.toList(),
            "additionalProperties" to false,
        )

    /** [parsed]는 JSON을 읽은 값이다(객체는 Map, 배열은 List, 숫자는 Number). JSON으로 읽히지 않았으면 null을 넘긴다. */
    fun validate(parsed: Any?): Validation {
        // 1. JSON으로 읽힘(객체여야 한다)
        val obj = parsed as? Map<*, *> ?: return Validation.Invalid(RejectionReason.NOT_JSON, "not a JSON object")
        val values = obj.entries.associate { (k, v) -> k.toString() to v }
        // 2. 필수 필드, 모르는 필드, 형
        fields.keys.firstOrNull { it !in values }?.let { return Validation.Invalid(RejectionReason.SCHEMA_INVALID, "missing $it") }
        values.keys.firstOrNull { it !in fields }?.let { return Validation.Invalid(RejectionReason.SCHEMA_INVALID, "unknown field") }
        for ((name, spec) in fields) {
            val v = values[name]
            val ok =
                when (spec) {
                    is FieldSpec.EnumValue -> v is String
                    is FieldSpec.NumberRange -> v is Number
                    is FieldSpec.EnumArray -> v is List<*> && v.all { it is String }
                    is FieldSpec.TextArray -> v is List<*> && v.all { it is String }
                    is FieldSpec.FlagObject -> v is Map<*, *> && v.keys.all { it is String } && v.values.all { it is Boolean }
                }
            if (!ok) return Validation.Invalid(RejectionReason.SCHEMA_INVALID, "wrong type for $name")
        }
        // 3. enum 값
        for ((name, spec) in fields) {
            val v = values[name]
            val bad =
                when (spec) {
                    is FieldSpec.EnumValue -> v !in spec.values
                    is FieldSpec.EnumArray -> (v as List<*>).any { it !in spec.values }
                    else -> false
                }
            if (bad) return Validation.Invalid(RejectionReason.ENUM_UNKNOWN, "unknown value in $name")
        }
        // 4. 숫자 범위
        for ((name, spec) in fields) {
            if (spec !is FieldSpec.NumberRange) continue
            val n = decimal(values[name] as Number) ?: return Validation.Invalid(RejectionReason.OUT_OF_RANGE, "$name is not finite")
            if (n < spec.min || n > spec.max) return Validation.Invalid(RejectionReason.OUT_OF_RANGE, "$name out of range")
        }
        // 5. 배열 길이와 글자 수
        for ((name, spec) in fields) {
            when (spec) {
                is FieldSpec.EnumArray -> {
                    val list = values[name] as List<*>
                    if (list.size > spec.maxItems) return Validation.Invalid(RejectionReason.TOO_LONG, "$name has too many items")
                    if (spec.minItems != null && list.size < spec.minItems) {
                        return Validation.Invalid(RejectionReason.SCHEMA_INVALID, "$name has too few items")
                    }
                    if (spec.unique && list.toSet().size != list.size) {
                        return Validation.Invalid(RejectionReason.SCHEMA_INVALID, "$name has duplicate items")
                    }
                }
                is FieldSpec.TextArray -> {
                    val list = values[name] as List<*>
                    if (list.size > spec.maxItems) return Validation.Invalid(RejectionReason.TOO_LONG, "$name has too many items")
                    if (list.any { (it as String).codePointCount(0, it.length) > spec.maxLength }) {
                        return Validation.Invalid(RejectionReason.TOO_LONG, "$name item too long")
                    }
                }
                is FieldSpec.FlagObject -> {
                    val flags = values[name] as Map<*, *>
                    if (spec.names.any { it !in flags }) {
                        return Validation.Invalid(
                            RejectionReason.SCHEMA_INVALID,
                            "$name is missing a flag",
                        )
                    }
                    if (flags.keys.any { it !in spec.names }) {
                        return Validation.Invalid(
                            RejectionReason.SCHEMA_INVALID,
                            "$name has an unknown flag",
                        )
                    }
                    val on = flags.values.count { it == true }
                    if (on < spec.minTrue || on > spec.maxTrue) {
                        return Validation.Invalid(
                            RejectionReason.SCHEMA_INVALID,
                            "$name must have ${spec.minTrue} to ${spec.maxTrue} flags on",
                        )
                    }
                }
                else -> Unit
            }
        }
        val normalized = values.mapValues { (k, v) -> if (fields[k] is FieldSpec.NumberRange) decimal(v as Number) else v }
        return Validation.Valid(normalized)
    }

    private fun decimal(n: Number): BigDecimal? =
        when (n) {
            is BigDecimal -> n
            is Double -> if (n.isFinite()) BigDecimal.valueOf(n) else null
            is Float -> if (n.isFinite()) BigDecimal.valueOf(n.toDouble()) else null
            else -> BigDecimal(n.toString())
        }

    companion object {
        const val REASON_MAX_LENGTH = 120
        const val MAX_REASONS = 3
        private val ZERO = BigDecimal.ZERO
        private val ONE = BigDecimal.ONE

        private fun schema(vararg f: Pair<String, FieldSpec>) = OutputSchema(linkedMapOf(*f))

        /** 공시 판정 `disclosure-v1`. */
        val DISCLOSURE: OutputSchema =
            schema(
                "impact" to FieldSpec.EnumValue(listOf("positive", "negative", "neutral")),
                "probability" to FieldSpec.NumberRange(ZERO, ONE),
                "category" to
                    FieldSpec.EnumValue(
                        listOf(
                            "earnings",
                            "guidance",
                            "capital_raise",
                            "buyback_dividend",
                            "m_and_a",
                            "contract",
                            "litigation_regulatory",
                            "management_change",
                            "ownership_change",
                            "routine",
                            "other",
                        ),
                    ),
                "materiality" to FieldSpec.EnumValue(listOf("high", "medium", "low")),
                "reasons" to FieldSpec.TextArray(REASON_MAX_LENGTH, MAX_REASONS),
            )

        /** 시장 분위기의 LLM 부분 `mood-v1`. */
        val MOOD: OutputSchema =
            schema(
                "direction" to FieldSpec.EnumValue(listOf("risk_on", "neutral", "risk_off")),
                "probability" to FieldSpec.NumberRange(ZERO, ONE),
                "drivers" to
                    FieldSpec.EnumArray(listOf("rates", "fx", "conflict", "trade", "oil", "policy", "earnings", "other"), null, 3, true),
                "reasons" to FieldSpec.TextArray(REASON_MAX_LENGTH, MAX_REASONS),
            )

        /** 매매 의견 `opinion-v3`(협의의 초안과 최종, ADR-0022 2절). `basis`는 다섯 칸을 켜고 끄며 1~3개가 켜진다. */
        val OPINION_V3: OutputSchema =
            schema(
                "action" to FieldSpec.EnumValue(listOf("buy", "sell", "hold")),
                "probability" to FieldSpec.NumberRange(ZERO, ONE),
                "basis" to FieldSpec.FlagObject(OpinionBasis.entries.map { it.wire }, 1, 3),
                "reasons" to FieldSpec.TextArray(REASON_MAX_LENGTH, MAX_REASONS),
            )

        /** 검토 `review-v1` (ADR-0022 2절). 반박 코드 0~3개, 되묻기 요청 0~2개(겹치면 버림), 확률 조정 -0.30~+0.10. */
        val REVIEW: OutputSchema =
            schema(
                "challenges" to FieldSpec.EnumArray(ReviewChallenge.entries.map { it.name }, null, 3, true),
                "requests" to FieldSpec.EnumArray(FollowUpRequest.entries.map { it.name }, null, 2, true),
                "probabilityAdjustment" to FieldSpec.NumberRange(OpinionReview.MIN_ADJUSTMENT, OpinionReview.MAX_ADJUSTMENT),
                "reasons" to FieldSpec.TextArray(REASON_MAX_LENGTH, MAX_REASONS),
            )

        /** 매매 의견 `opinion-v1`. */
        val OPINION: OutputSchema =
            schema(
                "action" to FieldSpec.EnumValue(listOf("buy", "sell", "hold")),
                "probability" to FieldSpec.NumberRange(ZERO, ONE),
                "basis" to FieldSpec.EnumArray(listOf("news", "disclosure", "chart", "mood", "holding"), 1, 3, true),
                "reasons" to FieldSpec.TextArray(REASON_MAX_LENGTH, MAX_REASONS),
            )
    }
}
