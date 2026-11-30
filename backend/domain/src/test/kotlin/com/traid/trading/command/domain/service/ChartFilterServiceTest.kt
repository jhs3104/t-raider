package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.ChartFilterResult
import com.traid.trading.command.domain.vo.ChartFilterRule
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.Rejection
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChartFilterServiceTest {
    private val rule = ChartFilterRule(enabled = true)
    private val d0 = LocalDate.of(2026, 9, 1)

    private fun c(
        i: Int,
        high: Double = 101.0,
    ) = DailyCandle(
        d0.plusDays(i.toLong()),
        BigDecimal.valueOf(100.0),
        BigDecimal.valueOf(high),
        BigDecimal.valueOf(99.0),
        BigDecimal.valueOf(100.0),
        BigDecimal.valueOf(1000.0),
    )

    private fun series(spikes: Map<Int, Double>): List<DailyCandle> = (0 until 40).map { i -> spikes[i]?.let { c(i, high = it) } ?: c(i) }

    private val withResistance = series(mapOf(10 to 110.0, 20 to 110.3))

    private val fallingHighs = series(mapOf(5 to 160.0, 14 to 150.0, 23 to 140.0))

    private fun check(
        price: String,
        candles: List<DailyCandle>,
        r: ChartFilterRule = rule,
    ) = ChartFilterService.check(r, BigDecimal(price), candles)

    private fun reason(result: ChartFilterResult) = (result as ChartFilterResult.Rejected).reason

    @Test
    fun passesWhenTheNearestResistanceIsAtLeastOneAtrAway() {
        val passed = check("105", withResistance) as ChartFilterResult.Passed
        assertEquals(110.15, passed.reading.resistance!!, 0.01)
        assertEquals(2.0, passed.reading.atr, 0.001)
        assertEquals(2.575, passed.reading.roomAtr!!, 0.01)
        assertNull(passed.reading.fallingTrendline)
        assertEquals(false, passed.reading.belowFallingTrendline)
    }

    @Test
    fun rejectsWhenTheResistanceIsCloserThanTheRoom() {
        val rejected = check("109", withResistance)
        assertEquals(Rejection.NO_ROOM_TO_RESISTANCE, reason(rejected))
        assertEquals("no_room_to_resistance", reason(rejected))
        assertEquals(0.575, (rejected as ChartFilterResult.Rejected).reading!!.roomAtr!!, 0.01)
        assertTrue(check("108.1", withResistance) is ChartFilterResult.Passed)
        assertTrue(check("109", withResistance, rule.copy(minRoomAtr = BigDecimal("0.5"))) is ChartFilterResult.Passed)
    }

    @Test
    fun passesWhenThereIsNoResistanceAboveThePrice() {
        val above = check("111", withResistance) as ChartFilterResult.Passed
        assertNull(above.reading.resistance)
        assertNull(above.reading.roomAtr)
        val none = check("100", series(emptyMap())) as ChartFilterResult.Passed
        assertNull(none.reading.resistance)
    }

    @Test
    fun rejectsBelowAnUnbrokenFallingTrendline() {
        val rejected = check("105", fallingHighs)
        assertEquals(Rejection.BELOW_FALLING_TRENDLINE, reason(rejected))
        assertEquals("below_falling_trendline", reason(rejected))
        val reading = assertNotNull((rejected as ChartFilterResult.Rejected).reading)
        assertEquals(122.2, reading.fallingTrendline!!, 0.5)
        assertTrue(reading.belowFallingTrendline)
    }

    @Test
    fun aPriceAboveTheFallingTrendlinePasses() {
        val passed = check("125", fallingHighs) as ChartFilterResult.Passed
        assertEquals(122.2, passed.reading.fallingTrendline!!, 0.5)
        assertEquals(false, passed.reading.belowFallingTrendline)
    }

    @Test
    fun theTrendlineCheckCanBeSwitchedOff() {
        val passed = check("105", fallingHighs, rule.copy(rejectBelowFallingTrendline = false)) as ChartFilterResult.Passed
        assertTrue(passed.reading.belowFallingTrendline)
    }

    @Test
    fun aBrokenFallingTrendlineDoesNotReject() {
        val last =
            DailyCandle(
                d0.plusDays(39),
                BigDecimal.valueOf(100.0),
                BigDecimal.valueOf(129.0),
                BigDecimal.valueOf(99.0),
                BigDecimal.valueOf(128.0),
                BigDecimal.valueOf(1000.0),
            )
        val broken = fallingHighs.dropLast(1) + last
        val result = check("121", broken)
        assertTrue(result is ChartFilterResult.Passed, "got $result")
        assertNull((result as ChartFilterResult.Passed).reading.fallingTrendline)
    }

    @Test
    fun noCandlesOrTooFewCandlesIsChartUnavailable() {
        assertEquals(Rejection.CHART_UNAVAILABLE, reason(check("105", emptyList())))
        assertEquals("chart_unavailable", reason(check("105", withResistance.takeLast(15))))
        assertNull((check("105", emptyList()) as ChartFilterResult.Rejected).reading)
    }

    @Test
    fun theRuleDefaultsAreOffAndTheRoomIsRangeChecked() {
        val d = ChartFilterRule()
        assertEquals(false, d.enabled)
        assertEquals(0, d.minRoomAtr.compareTo(BigDecimal.ONE))
        assertEquals(true, d.rejectBelowFallingTrendline)
        assertEquals(false, EntryRule().chartFilter.enabled)
        assertTrue(runCatching { ChartFilterRule(minRoomAtr = BigDecimal("-0.1")) }.isFailure)
        assertTrue(runCatching { ChartFilterRule(minRoomAtr = BigDecimal("10.1")) }.isFailure)
    }
}
