package com.traid.agent.infra.client

import com.traid.agent.infra.persistence.jsonToPlain
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OllamaAgentLlmParseTest {
    @Test
    fun arraysAndNestedObjectsAreConverted() {
        val v =
            OllamaAgentLlm.parse(
                """{"direction":"risk_on","probability":0.72,"drivers":["a","b"],"reasons":[],"nested":{"xs":[1,[2,3]],"ok":true}}""",
            )
        val expected =
            mapOf(
                "direction" to "risk_on",
                "probability" to BigDecimal("0.72"),
                "drivers" to listOf("a", "b"),
                "reasons" to emptyList<Any?>(),
                "nested" to mapOf("xs" to listOf(BigDecimal("1"), listOf(BigDecimal("2"), BigDecimal("3"))), "ok" to true),
            )
        assertEquals(expected, v)
    }

    @Test
    fun unreadableTextIsNull() {
        assertNull(OllamaAgentLlm.parse("not json {"))
    }
}

class JsonbPlainTest {
    @Test
    fun storedArraysAreRead() {
        assertEquals(mapOf("reasons" to listOf("x", "y"), "n" to listOf(BigDecimal("1"))), jsonToPlain("""{"reasons":["x","y"],"n":[1]}"""))
    }
}
