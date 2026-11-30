package com.traid.agent.command.domain.vo

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OutputSchemaTest {
    private fun opinion(vararg overrides: Pair<String, Any?>): Map<String, Any?> =
        linkedMapOf<String, Any?>(
            "action" to "buy",
            "probability" to BigDecimal("0.83"),
            "basis" to listOf("news", "chart"),
            "reasons" to listOf("호재 판정이 강하다"),
        ).apply { overrides.forEach { (k, v) -> if (v == REMOVE) remove(k) else put(k, v) } }

    private fun reasonOf(v: Validation) = (v as Validation.Invalid).reason

    @Test
    fun theFormatSchemaIsExactlyTheOneInTheAdr() {
        assertEquals(
            mapOf(
                "type" to "object",
                "properties" to
                    mapOf(
                        "action" to mapOf("enum" to listOf("buy", "sell", "hold")),
                        "probability" to mapOf("type" to "number", "minimum" to 0, "maximum" to 1),
                        "basis" to
                            mapOf(
                                "type" to "array",
                                "items" to mapOf("enum" to listOf("news", "disclosure", "chart", "mood", "holding")),
                                "minItems" to 1,
                                "maxItems" to 3,
                                "uniqueItems" to true,
                            ),
                        "reasons" to
                            mapOf("type" to "array", "items" to mapOf("type" to "string", "maxLength" to 120), "maxItems" to 3),
                    ),
                "required" to listOf("action", "probability", "basis", "reasons"),
                "additionalProperties" to false,
            ),
            OutputSchema.OPINION.format(),
        )
        assertEquals(false, OutputSchema.DISCLOSURE.format()["additionalProperties"])
        assertEquals(false, OutputSchema.MOOD.format()["additionalProperties"])
    }

    @Test
    fun aValidOutputPasses() {
        val v = OutputSchema.OPINION.validate(opinion())
        assertIs<Validation.Valid>(v)
        assertEquals(OpinionAction.BUY, TradeOpinion.from(v).action)
    }

    @Test
    fun notAnObjectIsNotJson() {
        assertEquals(RejectionReason.NOT_JSON, reasonOf(OutputSchema.OPINION.validate(null)))
        assertEquals(RejectionReason.NOT_JSON, reasonOf(OutputSchema.OPINION.validate(listOf(1, 2))))
    }

    @Test
    fun missingOrExtraFieldsOrWrongTypesAreSchemaInvalid() {
        assertEquals(RejectionReason.SCHEMA_INVALID, reasonOf(OutputSchema.OPINION.validate(opinion("basis" to REMOVE))))
        assertEquals(RejectionReason.SCHEMA_INVALID, reasonOf(OutputSchema.OPINION.validate(opinion("note" to "x"))))
        assertEquals(RejectionReason.SCHEMA_INVALID, reasonOf(OutputSchema.OPINION.validate(opinion("probability" to "0.8"))))
        assertEquals(RejectionReason.SCHEMA_INVALID, reasonOf(OutputSchema.OPINION.validate(opinion("reasons" to "one"))))
    }

    @Test
    fun unknownEnumValues() {
        assertEquals(RejectionReason.ENUM_UNKNOWN, reasonOf(OutputSchema.OPINION.validate(opinion("action" to "short"))))
        assertEquals(RejectionReason.ENUM_UNKNOWN, reasonOf(OutputSchema.OPINION.validate(opinion("basis" to listOf("rumor")))))
    }

    @Test
    fun numbersOutsideZeroToOneAreOutOfRange() {
        assertEquals(RejectionReason.OUT_OF_RANGE, reasonOf(OutputSchema.OPINION.validate(opinion("probability" to 1.2))))
        assertEquals(RejectionReason.OUT_OF_RANGE, reasonOf(OutputSchema.OPINION.validate(opinion("probability" to -0.1))))
        assertEquals(RejectionReason.OUT_OF_RANGE, reasonOf(OutputSchema.OPINION.validate(opinion("probability" to Double.NaN))))
    }

    @Test
    fun arraysAndTextAreCheckedLastAndNeverTruncated() {
        val long = "가".repeat(121)
        assertEquals(RejectionReason.TOO_LONG, reasonOf(OutputSchema.OPINION.validate(opinion("reasons" to listOf(long)))))
        assertEquals(RejectionReason.TOO_LONG, reasonOf(OutputSchema.OPINION.validate(opinion("reasons" to listOf("a", "b", "c", "d")))))
        assertEquals(
            RejectionReason.TOO_LONG,
            reasonOf(OutputSchema.OPINION.validate(opinion("basis" to listOf("news", "chart", "mood", "holding")))),
        )
        assertEquals(RejectionReason.SCHEMA_INVALID, reasonOf(OutputSchema.OPINION.validate(opinion("basis" to emptyList<String>()))))
        assertEquals(RejectionReason.SCHEMA_INVALID, reasonOf(OutputSchema.OPINION.validate(opinion("basis" to listOf("news", "news")))))
        // 120자 정확히는 통과한다
        assertIs<Validation.Valid>(OutputSchema.OPINION.validate(opinion("reasons" to listOf("가".repeat(120)))))
    }

    @Test
    fun theOrderIsRequiredThenEnumThenRangeThenLength() {
        // 여러 곳이 틀리면 앞 단계의 이유가 남는다
        assertEquals(
            RejectionReason.ENUM_UNKNOWN,
            reasonOf(OutputSchema.OPINION.validate(opinion("action" to "x", "probability" to 5, "reasons" to listOf("가".repeat(200))))),
        )
        assertEquals(
            RejectionReason.OUT_OF_RANGE,
            reasonOf(OutputSchema.OPINION.validate(opinion("probability" to 5, "reasons" to listOf("가".repeat(200))))),
        )
    }

    @Test
    fun disclosureAndMoodSchemas() {
        val d =
            OutputSchema.DISCLOSURE.validate(
                mapOf(
                    "impact" to "positive",
                    "probability" to 0.81,
                    "category" to "contract",
                    "materiality" to "high",
                    "reasons" to emptyList<String>(),
                ),
            )
        assertIs<Validation.Valid>(d)
        assertEquals(Materiality.HIGH, DisclosureAssessment.from(d).materiality)
        assertEquals(
            RejectionReason.ENUM_UNKNOWN,
            reasonOf(
                OutputSchema.DISCLOSURE.validate(
                    mapOf(
                        "impact" to "positive",
                        "probability" to 0.81,
                        "category" to "rumor",
                        "materiality" to "high",
                        "reasons" to emptyList<String>(),
                    ),
                ),
            ),
        )
        val m =
            OutputSchema.MOOD.validate(
                mapOf(
                    "direction" to "risk_off",
                    "probability" to 0.7,
                    "drivers" to listOf("conflict"),
                    "reasons" to listOf("전쟁"),
                ),
            )
        assertEquals(MoodState.RISK_OFF, MoodLlmReading.from(m as Validation.Valid).direction)
        // 분위기의 drivers는 비어 있어도 된다(minItems 없음), 중복은 안 된다
        assertIs<Validation.Valid>(
            OutputSchema.MOOD.validate(
                mapOf(
                    "direction" to "neutral",
                    "probability" to 0.5,
                    "drivers" to emptyList<String>(),
                    "reasons" to emptyList<String>(),
                ),
            ),
        )
        assertEquals(
            RejectionReason.SCHEMA_INVALID,
            reasonOf(
                OutputSchema.MOOD.validate(
                    mapOf(
                        "direction" to "neutral",
                        "probability" to 0.5,
                        "drivers" to listOf("fx", "fx"),
                        "reasons" to emptyList<String>(),
                    ),
                ),
            ),
        )
    }

    private companion object {
        val REMOVE = Any()
    }
}
