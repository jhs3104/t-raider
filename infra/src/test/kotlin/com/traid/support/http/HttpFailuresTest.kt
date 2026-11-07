package com.traid.support.http

import org.springframework.web.client.ResourceAccessException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class HttpFailuresTest {
    @Test
    fun rewrapsRequestFailureWithoutOriginalMessageOrCause() {
        val secret = "https://x.example/?api_key=SECRET"
        val e =
            assertFailsWith<IllegalStateException> {
                HttpFailures.redacted("테스트 실패:") { throw ResourceAccessException(secret) }
            }
        assertEquals("테스트 실패: ResourceAccessException", e.message)
        assertFalse(e.message.orEmpty().contains("SECRET"))
        assertEquals(null, e.cause)
    }

    @Test
    fun emptyBodyFailsWithGivenMessage() {
        val e = assertFailsWith<IllegalStateException> { HttpFailures.parseJson(null, "빈 응답") }
        assertEquals("빈 응답", e.message)
    }
}
