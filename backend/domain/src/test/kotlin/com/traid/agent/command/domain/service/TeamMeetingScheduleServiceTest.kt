package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.common.Market
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TeamMeetingScheduleServiceTest {
    private val weekdays: (LocalDate) -> Boolean = { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
    private val monday = LocalDate.of(2026, 12, 7)

    @Test
    fun krMeetsFortyMinutesBeforeOpenAtElevenThirtyAndThirtyMinutesBeforeClose() {
        assertEquals(
            mapOf(
                MeetingSlot.PRE_OPEN to Instant.parse("2026-12-06T23:20:00Z"),
                MeetingSlot.MIDDAY to Instant.parse("2026-12-07T02:30:00Z"),
                MeetingSlot.PRE_CLOSE to Instant.parse("2026-12-07T06:00:00Z"),
            ),
            TeamMeetingScheduleService.slotTimes(Market.KR, monday),
        )
    }

    @Test
    fun usMiddayIsThreeHoursAfterOpenInBothWinterAndSummerTime() {
        assertEquals(
            mapOf(
                MeetingSlot.PRE_OPEN to Instant.parse("2026-12-07T13:50:00Z"),
                MeetingSlot.MIDDAY to Instant.parse("2026-12-07T17:30:00Z"),
                MeetingSlot.PRE_CLOSE to Instant.parse("2026-12-07T20:30:00Z"),
            ),
            TeamMeetingScheduleService.slotTimes(Market.US, monday),
        )
        assertEquals(
            mapOf(
                MeetingSlot.PRE_OPEN to Instant.parse("2026-07-06T12:50:00Z"),
                MeetingSlot.MIDDAY to Instant.parse("2026-07-06T16:30:00Z"),
                MeetingSlot.PRE_CLOSE to Instant.parse("2026-07-06T19:30:00Z"),
            ),
            TeamMeetingScheduleService.slotTimes(Market.US, LocalDate.of(2026, 7, 6)),
        )
    }

    @Test
    fun aMeetingIsDueOnlyWithinThirtyMinutesOfItsTimeOnATradingDay() {
        assertEquals(
            TeamMeetingScheduleService.Due(monday, MeetingSlot.MIDDAY, Instant.parse("2026-12-07T02:30:00Z")),
            TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-07T02:30:00Z"), weekdays),
        )
        assertEquals(
            MeetingSlot.MIDDAY,
            TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-07T02:59:59Z"), weekdays)?.slot,
        )
        assertNull(TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-07T03:00:00Z"), weekdays))
        assertNull(TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-07T02:29:59Z"), weekdays))
        assertEquals(
            TeamMeetingScheduleService.Due(monday, MeetingSlot.PRE_OPEN, Instant.parse("2026-12-06T23:20:00Z")),
            TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-06T23:30:00Z"), weekdays),
        )
        assertEquals(
            MeetingSlot.PRE_CLOSE,
            TeamMeetingScheduleService.due(Market.US, Instant.parse("2026-12-07T20:45:00Z"), weekdays)?.slot,
        )
        assertNull(TeamMeetingScheduleService.due(Market.KR, Instant.parse("2026-12-05T02:40:00Z"), weekdays))
    }

    @Test
    fun nextAfterIsTheNextMeetingSkippingNonTradingDays() {
        assertEquals(
            Instant.parse("2026-12-07T06:00:00Z"),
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
}
