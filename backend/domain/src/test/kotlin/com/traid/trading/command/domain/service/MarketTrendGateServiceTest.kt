package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.MarketTrendGate
import com.traid.trading.command.domain.vo.Rejection
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MarketTrendGateServiceTest {
    private val gate = MarketTrendGate(enabled = true)
    private val d0 = LocalDate.of(2026, 9, 1)

    private fun closes(values: List<Int>) = values.mapIndexed { i, v -> DailyClose(d0.plusDays(i.toLong()), BigDecimal(v)) }

    private val last = d0.plusDays(59)

    @Test
    fun aLastCloseAboveTheSixtyDayAverageOpensTheGate() {
        val d = MarketTrendGateService.decide(gate, closes(List(59) { 100 } + 160), last)
        assertTrue(d.open)
        assertEquals(null, d.reason)
        assertEquals(last, d.barDate)
        assertEquals(0, d.close!!.compareTo(BigDecimal(160)))
        assertEquals(0, d.sma!!.compareTo(BigDecimal(101)))
    }

    @Test
    fun aLastCloseAtOrBelowTheAverageClosesIt() {
        val below = MarketTrendGateService.decide(gate, closes(List(59) { 100 } + 90), last)
        assertFalse(below.open)
        assertEquals(Rejection.MARKET_TREND_DOWN, below.reason)
        assertEquals("market_trend_down", below.reason)
        val flat = MarketTrendGateService.decide(gate, closes(List(60) { 100 }), last)
        assertFalse(flat.open, "equal to the average is not above it")
    }

    @Test
    fun missingOrShortIndexBarsCloseTheGate() {
        assertEquals(Rejection.MARKET_TREND_UNKNOWN, MarketTrendGateService.decide(gate, emptyList(), last).reason)
        val short = MarketTrendGateService.decide(gate, closes(List(59) { 100 }).drop(1) + DailyClose(last, BigDecimal(160)), last)
        assertFalse(short.open, "59 closes cannot make a 60-day average")
        assertEquals("market_trend_unknown", short.reason)
        val stale = MarketTrendGateService.decide(gate, closes(List(60) { 100 + it }), last.plusDays(1))
        assertFalse(stale.open, "the bar of the last completed day is missing")
        assertEquals(Rejection.MARKET_TREND_UNKNOWN, stale.reason)
    }

    @Test
    fun barsAfterTheLastCompletedDayAreNotRead() {
        val withFuture = closes(List(59) { 100 } + 160 + 10)
        assertTrue(MarketTrendGateService.decide(gate, withFuture, last).open)
        assertFalse(MarketTrendGateService.decide(gate, withFuture.reversed(), last.plusDays(1)).open, "order does not matter")
    }
}
