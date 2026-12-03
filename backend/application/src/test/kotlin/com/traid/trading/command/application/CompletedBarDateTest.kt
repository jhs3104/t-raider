package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.vo.RuleSet
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals

class CompletedBarDateTest {
    private val wed = LocalDate.of(2026, 11, 18)
    private val tue = wed.minusDays(1)
    private val weekdays = TradingCalendar { _, d -> d.dayOfWeek.value in 1..5 }
    private val wedHoliday = TradingCalendar { _, d -> d.dayOfWeek.value in 1..5 && d != wed }

    private fun kst(s: String) = Instant.parse("$s+09:00")

    @Test
    fun afterTheCloseTodayIsComplete() {
        assertEquals(wed, CompletedBarDate.of(Market.KR, kst("2026-11-18T16:00:00"), weekdays))
    }

    @Test
    fun duringTheSessionOrBeforeTheOpenThePreviousTradingDayIs() {
        assertEquals(tue, CompletedBarDate.of(Market.KR, kst("2026-11-18T10:00:00"), weekdays))
        assertEquals(tue, CompletedBarDate.of(Market.KR, kst("2026-11-18T08:00:00"), weekdays))
        val friday = LocalDate.of(2026, 11, 13)
        assertEquals(friday, CompletedBarDate.of(Market.KR, kst("2026-11-16T10:00:00"), weekdays), "Monday looks back to Friday")
    }

    @Test
    fun aHolidayIsSkipped() {
        assertEquals(tue, CompletedBarDate.of(Market.KR, kst("2026-11-18T16:00:00"), wedHoliday))
        assertEquals(tue, CompletedBarDate.of(Market.KR, kst("2026-11-19T10:00:00"), wedHoliday))
    }

    @Test
    fun anUnreadableCalendarTreatsWeekdaysAsTradingDays() {
        val broken = TradingCalendar { _, _ -> error("calendar down") }
        assertEquals(wed, CompletedBarDate.of(Market.KR, kst("2026-11-18T16:00:00"), broken))
        assertEquals(LocalDate.of(2026, 11, 20), CompletedBarDate.of(Market.KR, kst("2026-11-21T12:00:00"), broken))
    }

    @Test
    fun theScannerAndTheTrendGateUseTheSameDate() {
        val scanner = PullbackScanner(RuleSet("v", "jev"), FakeQuotes(), wedHoliday)
        for (t in listOf("2026-11-18T08:00:00", "2026-11-18T16:00:00", "2026-11-19T10:00:00", "2026-11-19T16:00:00")) {
            assertEquals(CompletedBarDate.of(Market.KR, kst(t), wedHoliday), scanner.lastCompletedDate(Market.KR, kst(t)), t)
        }
    }
}
