package com.traid.news.command.domain.vo

import com.traid.news.command.domain.service.ExternalKeys
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class ExternalKeyTest {
    @Test
    fun urlKeyIgnoresTrackingParams() {
        assertEquals(
            ExternalKeys.ofUrl("https://news.example.com/a/1"),
            ExternalKeys.ofUrl("https://News.example.com/a/1/?utm_source=x"),
        )
    }

    @Test
    fun nonTrackingQueryIsKept() {
        assertNotEquals(
            ExternalKeys.ofUrl("https://news.example.com/a?id=1"),
            ExternalKeys.ofUrl("https://news.example.com/a?id=2"),
        )
        assertEquals(
            ExternalKeys.ofUrl("https://news.example.com/a?id=1"),
            ExternalKeys.ofUrl("https://news.example.com/a?id=1&utm_medium=m"),
        )
    }

    @Test
    fun overlongUrlKeyIsHashed() {
        val url = "https://news.example.com/a?q=" + "x".repeat(3000)
        val key = ExternalKeys.ofUrl(url)
        val normalized = "https://news.example.com/a?q=" + "x".repeat(3000)
        val sha =
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest(normalized.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        assertEquals("h:$sha", key.value)
        assertEquals(66, key.value.length)
        // 정규화한 뒤에 해시하므로 추적 파라미터나 대소문자가 달라도 같은 키다.
        assertEquals(key, ExternalKeys.ofUrl("https://NEWS.example.com/a/?q=" + "x".repeat(3000) + "&utm_source=y"))
    }

    @Test
    fun keyAtTheLimitIsKeptAsIs() {
        val url = "https://n.example/" + "y".repeat(1000 - "https://n.example/".length)
        assertEquals(1000, url.length)
        assertEquals(url, ExternalKeys.ofUrl(url).value)
    }

    @Test
    fun dartAndEdgarKeysAreNamespaced() {
        assertEquals("dart:20261107000123", ExternalKeys.ofDart("20261107000123").value)
        assertEquals("edgar:0000320193-26-000001", ExternalKeys.ofEdgar("0000320193-26-000001").value)
    }
}
