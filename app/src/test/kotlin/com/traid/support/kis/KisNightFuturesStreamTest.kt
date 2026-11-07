package com.traid.support.kis

import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals

class KisNightFuturesStreamTest {
    @Test
    fun reconnectsWithBackoff() {
        val seconds = (0..9).map { KisNightFuturesStream.reconnectDelay(it).seconds }
        assertEquals(listOf(5L, 10, 20, 40, 80, 160, 300, 300, 300, 300), seconds)
        assertEquals(Duration.ofMinutes(5), KisNightFuturesStream.reconnectDelay(10_000))
        assertEquals(Duration.ofSeconds(5), KisNightFuturesStream.reconnectDelay(-3))
    }

    @Test
    fun nextRefreshIsDailyAt1750Kst() {
        // 17:50 KST = 08:50 UTC
        assertEquals(Instant.parse("2026-11-07T08:50:00Z"), KisNightFuturesStream.nextRefreshAt(Instant.parse("2026-11-07T02:00:00Z")))
        assertEquals(Instant.parse("2026-11-08T08:50:00Z"), KisNightFuturesStream.nextRefreshAt(Instant.parse("2026-11-07T08:50:00Z")))
        assertEquals(Instant.parse("2026-11-08T08:50:00Z"), KisNightFuturesStream.nextRefreshAt(Instant.parse("2026-11-07T20:00:00Z")))
    }
}
