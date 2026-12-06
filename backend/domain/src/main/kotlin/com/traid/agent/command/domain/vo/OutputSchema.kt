package com.traid.agent.command.domain.vo

import java.math.BigDecimal

/** 버린 출력의 이유(ADR-0021 3절). 표에는 wire가 남는다. */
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
        // 정수 경계(0, 1)는 정수로 쓴다. 바꾸면 고정한 프롬프트의 fingerprint가 바뀐다.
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

    /** 켜고 끄는 칸 묶음(ADR-0022 2절의 basis). 배열과 달리 같은 값을 두 번 쓸 수 없다. */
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

    /** 길이는 코드 포인트로 잰다. */
    data class Text(
        val maxLength: Int,
    ) : FieldSpec {
        override fun jsonSchema(): Map<String, Any> = mapOf("type" to "string", "maxLength" to maxLength)
    }

    data object Flag : FieldSpec {
        override fun jsonSchema(): Map<String, Any> = mapOf("type" to "boolean")
    }

    data class WholeNumber(
        val min: Int,
        val max: Int,
    ) : FieldSpec {
        override fun jsonSchema(): Map<String, Any> = mapOf("type" to "integer", "minimum" to min, "maximum" to max)
    }

    /** null이면 값을 내지 않은 것이다. */
    data class OptionalNumber(
        val min: BigDecimal,
        val max: BigDecimal,
    ) : FieldSpec {
        override fun jsonSchema(): Map<String, Any> = mapOf("type" to listOf("number", "null"), "minimum" to min, "maximum" to max)
    }

    /** com.traid.common.Symbol과 같은 모양이다. */
    data object SymbolCode : FieldSpec {
        val PATTERN = Regex("^[A-Za-z0-9.\\-]{1,12}$")

        override fun jsonSchema(): Map<String, Any> = mapOf("type" to "string", "pattern" to PATTERN.pattern)
    }

    /** 원소마다 [SymbolCode]와 같은 모양이다. */
    data class SymbolArray(
        val maxItems: Int,
    ) : FieldSpec {
        override fun jsonSchema(): Map<String, Any> = mapOf("type" to "array", "items" to SymbolCode.jsonSchema(), "maxItems" to maxItems)
    }

    /** 원소 하나라도 [item]에 어긋나면 전체가 어긋난 것이다. */
    data class ObjectArray(
        val item: OutputSchema,
        val maxItems: Int,
    ) : FieldSpec {
        override fun jsonSchema(): Map<String, Any> = mapOf("type" to "array", "items" to item.format(), "maxItems" to maxItems)
    }
}

/** 실패 설명에는 필드 이름만 싣고 값은 싣지 않는다. */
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
 * 에이전트의 고정 출력 스키마(ADR-0021 5절). Ollama가 format을 어디까지 강제하는지 확인되지 않아서 validate가 기준이다. 하나라도 어긋나면 버리고, 고쳐서 살리지 않는다.
 * [optional]은 내지 않아도 되는 배열 칸이고, 없으면 빈 목록으로 본다.
 */
class OutputSchema(
    val fields: LinkedHashMap<String, FieldSpec>,
    val optional: Set<String> = emptySet(),
) {
    init {
        require(optional.all { fields[it] is FieldSpec.ObjectArray }) { "only an object array can be optional" }
    }

    fun format(): Map<String, Any> =
        mapOf(
            "type" to "object",
            "properties" to fields.mapValues { it.value.jsonSchema() },
            "required" to fields.keys.filter { it !in optional },
            "additionalProperties" to false,
        )

    fun validate(parsed: Any?): Validation {
        val obj = parsed as? Map<*, *> ?: return Validation.Invalid(RejectionReason.NOT_JSON, "not a JSON object")
        val given = obj.entries.associate { (k, v) -> k.toString() to v }
        val values = given + optional.filter { it !in given }.associateWith { emptyList<Any?>() }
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
                    is FieldSpec.Text -> v is String
                    is FieldSpec.Flag -> v is Boolean
                    is FieldSpec.WholeNumber -> v is Number && decimal(v)?.let { it.stripTrailingZeros().scale() <= 0 } == true
                    is FieldSpec.OptionalNumber -> v == null || v is Number
                    is FieldSpec.SymbolCode -> v is String
                    is FieldSpec.SymbolArray -> v is List<*> && v.all { it is String }
                    is FieldSpec.ObjectArray -> v is List<*> && v.all { it is Map<*, *> }
                }
            if (!ok) return Validation.Invalid(RejectionReason.SCHEMA_INVALID, "wrong type for $name")
        }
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
        for ((name, spec) in fields) {
            if (spec !is FieldSpec.NumberRange) continue
            val n = decimal(values[name] as Number) ?: return Validation.Invalid(RejectionReason.OUT_OF_RANGE, "$name is not finite")
            if (n < spec.min || n > spec.max) return Validation.Invalid(RejectionReason.OUT_OF_RANGE, "$name out of range")
        }
        for ((name, spec) in fields) {
            val v = values[name]
            val outOfRange =
                when (spec) {
                    is FieldSpec.WholeNumber -> decimal(v as Number)!!.let { it < BigDecimal(spec.min) || it > BigDecimal(spec.max) }
                    is FieldSpec.OptionalNumber ->
                        v != null && (decimal(v as Number)?.let { it < spec.min || it > spec.max } ?: true)
                    else -> false
                }
            if (outOfRange) return Validation.Invalid(RejectionReason.OUT_OF_RANGE, "$name out of range")
        }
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
                is FieldSpec.Text -> {
                    val text = values[name] as String
                    if (text.codePointCount(0, text.length) > spec.maxLength) {
                        return Validation.Invalid(RejectionReason.TOO_LONG, "$name too long")
                    }
                }
                is FieldSpec.SymbolCode -> {
                    if (!FieldSpec.SymbolCode.PATTERN.matches(values[name] as String)) {
                        return Validation.Invalid(RejectionReason.SCHEMA_INVALID, "$name is not a symbol")
                    }
                }
                is FieldSpec.SymbolArray -> {
                    val list = values[name] as List<*>
                    if (list.size > spec.maxItems) return Validation.Invalid(RejectionReason.TOO_LONG, "$name has too many items")
                    if (list.any { !FieldSpec.SymbolCode.PATTERN.matches(it as String) }) {
                        return Validation.Invalid(RejectionReason.SCHEMA_INVALID, "$name has a non-symbol")
                    }
                }
                is FieldSpec.ObjectArray -> {
                    val list = values[name] as List<*>
                    if (list.size > spec.maxItems) return Validation.Invalid(RejectionReason.TOO_LONG, "$name has too many items")
                    for (item in list) {
                        val r = spec.item.validate(item)
                        if (r is Validation.Invalid) return Validation.Invalid(r.reason, "$name item: ${r.detail}")
                    }
                }
                else -> Unit
            }
        }
        val normalized =
            values.mapValues { (k, v) ->
                when (val spec = fields[k]) {
                    is FieldSpec.NumberRange -> decimal(v as Number)
                    is FieldSpec.OptionalNumber -> (v as Number?)?.let(::decimal)
                    is FieldSpec.WholeNumber -> decimal(v as Number)!!.toInt()
                    is FieldSpec.ObjectArray -> (v as List<*>).map { (spec.item.validate(it) as Validation.Valid).values }
                    else -> v
                }
            }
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

        val MOOD: OutputSchema =
            schema(
                "direction" to FieldSpec.EnumValue(listOf("risk_on", "neutral", "risk_off")),
                "probability" to FieldSpec.NumberRange(ZERO, ONE),
                "drivers" to
                    FieldSpec.EnumArray(listOf("rates", "fx", "conflict", "trade", "oil", "policy", "earnings", "other"), null, 3, true),
                "reasons" to FieldSpec.TextArray(REASON_MAX_LENGTH, MAX_REASONS),
            )

        val OPINION_V3: OutputSchema =
            schema(
                "action" to FieldSpec.EnumValue(listOf("buy", "sell", "hold")),
                "probability" to FieldSpec.NumberRange(ZERO, ONE),
                "basis" to FieldSpec.FlagObject(OpinionBasis.entries.map { it.wire }, 1, 3),
                "reasons" to FieldSpec.TextArray(REASON_MAX_LENGTH, MAX_REASONS),
            )

        val REVIEW: OutputSchema =
            schema(
                "challenges" to FieldSpec.EnumArray(ReviewChallenge.entries.map { it.name }, null, 3, true),
                "requests" to FieldSpec.EnumArray(FollowUpRequest.entries.map { it.name }, null, 2, true),
                "probabilityAdjustment" to FieldSpec.NumberRange(OpinionReview.MIN_ADJUSTMENT, OpinionReview.MAX_ADJUSTMENT),
                "reasons" to FieldSpec.TextArray(REASON_MAX_LENGTH, MAX_REASONS),
            )

        val OPINION: OutputSchema =
            schema(
                "action" to FieldSpec.EnumValue(listOf("buy", "sell", "hold")),
                "probability" to FieldSpec.NumberRange(ZERO, ONE),
                "basis" to FieldSpec.EnumArray(listOf("news", "disclosure", "chart", "mood", "holding"), 1, 3, true),
                "reasons" to FieldSpec.TextArray(REASON_MAX_LENGTH, MAX_REASONS),
            )
    }
}
