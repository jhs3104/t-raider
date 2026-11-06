package com.traid.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class MarketSessionsTest {
    private val seoul = ZoneId.of("Asia/Seoul")

    @Test
    fun krSessionIsNineToThreeThirtySeoul() {
        val (open, close) = MarketSessions.regularSession(Market.KR, LocalDate.of(2026, 11, 9))
        assertEquals(ZonedDateTime.parse("2026-11-09T09:00+09:00[Asia/Seoul]"), open)
        assertEquals(ZonedDateTime.parse("2026-11-09T15:30+09:00[Asia/Seoul]"), close)
    }

    @Test
    fun usSessionFollowsDaylightSaving() {
        val summer = MarketSessions.regularSession(Market.US, LocalDate.of(2026, 7, 1)).first
        assertEquals("2026-07-01T22:30+09:00", summer.withZoneSameInstant(seoul).toOffsetDateTime().toString())
        val winter = MarketSessions.regularSession(Market.US, LocalDate.of(2026, 12, 1)).first
        assertEquals("2026-12-01T23:30+09:00", winter.withZoneSameInstant(seoul).toOffsetDateTime().toString())
    }

    @Test
    fun statusBeforeDuringAfterAndHoliday() {
        fun at(time: String) = ZonedDateTime.parse("2026-11-09T$time+09:00[Asia/Seoul]").toInstant()
        val always = { _: LocalDate -> true }
        assertEquals(SessionStatus.PRE_OPEN, MarketSessions.status(Market.KR, at("08:00"), always))
        assertEquals(SessionStatus.OPEN, MarketSessions.status(Market.KR, at("10:00"), always))
        assertEquals(SessionStatus.CLOSED, MarketSessions.status(Market.KR, at("16:00"), always))
        assertEquals(SessionStatus.HOLIDAY, MarketSessions.status(Market.KR, at("10:00")) { false })
    }
}
