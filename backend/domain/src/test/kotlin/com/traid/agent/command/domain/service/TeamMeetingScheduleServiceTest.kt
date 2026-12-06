package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.common.Market
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-0038 1절: 정해진 회의는 정규장 시작 40분 전 하나다. 장중·마감 전 회의는 사건 회의가 맡는다. */
class TeamMeetingScheduleServiceTest {
    private val weekdays: (LocalDate) -> Boolean = { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
    private val monday = LocalDate.of(2026, 12, 7)

    @Test
    fun theOnlyScheduledMeetingIsFortyMinutesBeforeTheOpen() {
        assertEquals(
            mapOf(MeetingSlot.PRE_OPEN to Instant.parse("2026-12-06T23:20:00Z")),
            TeamMeetingScheduleService.slotTimes(Market.KR, monday),
        )
        assertEquals(
            mapOf(MeetingSlot.PRE_OPEN to Instant.parse("2026-12-07T13:50:00Z")),
            TeamMeetingScheduleService.slotTimes(Market.US, monday),
        )
        assertEquals(
            mapOf(MeetingSlot.PRE_OPEN to Instant.parse("2026-07-06T12:50:00Z")),
            TeamMeetingScheduleService.slotTimes(Market.US, LocalDate.of(2026, 7, 6)),
        )
    }

    @Test
    fun aMeetingIsDueOnlyWithinThirtyMinutesOfThePreOpenTimeOnATradingDay() {
        assertEquals(
            TeamMeetingScheduleService.Due(monday, MeetingSlot.PRE_OPEN, Instant.parse("2026-12-06T23:20:00Z")),
            TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-06T23:30:00Z"), weekdays),
        )
        assertNull(TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-06T23:50:00Z"), weekdays))
        assertNull(TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-06T23:19:59Z"), weekdays))
        // 옛 장중(11:30)과 마감 전(15:00) 시각에는 정해진 회의가 없다.
        assertNull(TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-07T02:30:00Z"), weekdays))
        assertNull(TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-07T06:00:00Z"), weekdays))
        assertNull(TeamMeetingScheduleService.due(Market.US, Instant.parse("2026-12-07T20:45:00Z"), weekdays))
        assertEquals(MeetingSlot.PRE_OPEN, TeamMeetingScheduleService.due(Market.US, Instant.parse("2026-12-07T14:00:00Z"), weekdays)?.slot)
        assertNull(TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-05T23:30:00Z"), weekdays))
    }

    @Test
    fun nextAfterIsTheNextPreOpenSkippingNonTradingDays() {
        assertEquals(
            Instant.parse("2026-12-07T23:20:00Z"),
            TeamMeetingScheduleService.nextAfter(Market.KR, Instant.parse("2026-12-07T02:30:00Z"), weekdays),
        )
        assertEquals(
            Instant.parse("2026-12-06T23:20:00Z"),
            TeamMeetingScheduleService.nextAfter(Market.KR, Instant.parse("2026-12-04T06:00:00Z"), weekdays),
        )
        assertEquals(
            Instant.parse("2026-12-07T13:50:00Z"),
            TeamMeetingScheduleService.nextAfter(Market.US, Instant.parse("2026-12-04T20:30:00Z"), weekdays),
        )
        assertEquals(
            Instant.parse("2026-12-08T13:50:00Z"),
            TeamMeetingScheduleService.nextAfter(Market.US, Instant.parse("2026-12-08T03:00:00Z"), weekdays),
        )
        val at = Instant.parse("2026-12-07T02:30:00Z")
        assertEquals(at.plusSeconds(14L * 24 * 3600), TeamMeetingScheduleService.nextAfter(Market.KR, at) { false })
    }

    @Test
    fun theRegularSessionIsFromOpenUntilBeforeTheCloseOnATradingDay() {
        assertTrue(TeamMeetingScheduleService.inRegularSession(Market.KR, Instant.parse("2026-12-07T00:00:00Z"), weekdays))
        assertTrue(TeamMeetingScheduleService.inRegularSession(Market.KR, Instant.parse("2026-12-07T06:29:59Z"), weekdays))
        assertFalse(TeamMeetingScheduleService.inRegularSession(Market.KR, Instant.parse("2026-12-07T06:30:00Z"), weekdays))
        assertFalse(TeamMeetingScheduleService.inRegularSession(Market.KR, Instant.parse("2026-12-06T23:59:59Z"), weekdays))
        assertFalse(TeamMeetingScheduleService.inRegularSession(Market.KR, Instant.parse("2026-12-05T02:00:00Z"), weekdays))
        assertTrue(TeamMeetingScheduleService.inRegularSession(Market.US, Instant.parse("2026-12-07T14:30:00Z"), weekdays))
        assertFalse(TeamMeetingScheduleService.inRegularSession(Market.US, Instant.parse("2026-12-07T21:00:00Z"), weekdays))
    }

    @Test
    fun anEventDecisionIsValidUntilTheCloseOfItsSession() {
        assertEquals(
            Instant.parse("2026-12-07T06:30:00Z"),
            TeamMeetingScheduleService.eventValidUntil(Market.KR, Instant.parse("2026-12-07T02:30:00Z"), weekdays),
        )
        assertEquals(
            Instant.parse("2026-12-07T21:00:00Z"),
            TeamMeetingScheduleService.eventValidUntil(Market.US, Instant.parse("2026-12-07T15:00:00Z"), weekdays),
        )
    }

    /** 장 마감 뒤에 끝난 사건 회의의 결정은 곧바로 만료된다. 다음 장전 회의까지 남아 있지 않는다. */
    @Test
    fun anEventDecisionMadeAfterTheCloseExpiresAtOnce() {
        for (at in listOf("2026-12-07T06:30:00Z", "2026-12-07T06:41:00Z", "2026-12-07T14:59:00Z")) {
            val decided = Instant.parse(at)
            assertEquals(decided, TeamMeetingScheduleService.eventValidUntil(Market.KR, decided, weekdays), at)
        }
        val us = Instant.parse("2026-12-07T21:05:00Z")
        assertEquals(us, TeamMeetingScheduleService.eventValidUntil(Market.US, us, weekdays))
    }
}
