package com.traid.trading.command.domain.vo

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RollingBacktestSummaryTest {
    private val day = LocalDate.of(2026, 1, 5)

    private fun w(
        pnl: Int,
        dd: Int,
    ) = RollingWindow(day, day.plusDays(119), 10, BigDecimal(pnl), BigDecimal(dd), null)

    @Test
    fun medianShareAndDrawdownAreTakenOverWindows() {
        val s = RollingBacktestSummary.of(listOf(w(10, 100), w(-5, 300), w(20, 200)), BigDecimal("30000"))
        assertEquals(3, s.windows)
        assertEquals(0, BigDecimal(10).compareTo(s.medianNetPnlKrw))
        assertEquals(2, s.positiveWindows)
        assertEquals(0, BigDecimal(200).compareTo(s.medianMaxDrawdownKrw))
        assertEquals(0, BigDecimal(150_000).compareTo(s.drawdownLimitKrw), "five days of the daily loss limit")
        assertTrue(s.passed, "two of three windows positive is enough")

        val even = RollingBacktestSummary.of(listOf(w(10, 100), w(-6, 300), w(20, 200), w(30, 100)), BigDecimal("30000"))
        assertEquals(0, BigDecimal(15).compareTo(even.medianNetPnlKrw))
        assertEquals(0, BigDecimal(150).compareTo(even.medianMaxDrawdownKrw))
    }

    @Test
    fun eachCriterionCanFailOnItsOwn() {
        assertFalse(RollingBacktestSummary.of(listOf(w(-10, 100), w(-5, 100), w(20, 100)), BigDecimal("30000")).passed, "median")
        val share = RollingBacktestSummary.of(listOf(w(10, 100), w(10, 100), w(-5, 100), w(-5, 100), w(10, 100)), BigDecimal("30000"))
        assertTrue(share.medianNetPnlKrw!! > BigDecimal.ZERO)
        assertFalse(share.passed, "3 of 5 is under two thirds")
        val deep = RollingBacktestSummary.of(listOf(w(10, 150_001), w(10, 150_001), w(10, 1)), BigDecimal("30000"))
        assertFalse(deep.passed, "median drawdown over five daily limits")
        assertTrue(RollingBacktestSummary.of(listOf(w(10, 150_000)), BigDecimal("30000")).passed, "the limit itself is inside")
        val none = RollingBacktestSummary.of(emptyList(), BigDecimal("30000"))
        assertNull(none.medianNetPnlKrw)
        assertFalse(none.passed)
    }
}
