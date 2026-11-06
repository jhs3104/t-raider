package com.traid.news.command.domain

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
    fun dartAndEdgarKeysAreNamespaced() {
        assertEquals("dart:20261107000123", ExternalKeys.ofDart("20261107000123").value)
        assertEquals("edgar:0000320193-26-000001", ExternalKeys.ofEdgar("0000320193-26-000001").value)
    }
}
