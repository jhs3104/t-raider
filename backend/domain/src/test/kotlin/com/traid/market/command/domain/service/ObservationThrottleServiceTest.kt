package com.traid.market.command.domain.service

import com.traid.market.command.domain.entity.IndicatorObservation
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ObservationThrottleServiceTest {
    private fun obs(
        at: String,
        value: String,
    ) = IndicatorObservation("KOSPI", Instant.parse(at), BigDecimal(value), null, "t")

    private val last = obs("2026-11-09T01:00:00Z", "2500.0")

    @Test
    fun firstObservationIsRecorded() {
        assertTrue(ObservationThrottleService.shouldRecord(null, last))
    }

    @Test
    fun sameValueAndTimeIsSkipped() {
        assertFalse(ObservationThrottleService.shouldRecord(last, obs("2026-11-09T01:00:00Z", "2500.00")))
    }

    @Test
    fun newerTimeWithSameValueWithinAMinuteIsSkipped() {
        assertFalse(ObservationThrottleService.shouldRecord(last, obs("2026-11-09T01:00:59Z", "2500.0")))
    }

    @Test
    fun changeWithinAMinuteIsThrottled() {
        assertFalse(ObservationThrottleService.shouldRecord(last, obs("2026-11-09T01:00:30Z", "2501.0")))
    }

    @Test
    fun changeAfterAMinuteIsRecorded() {
        assertTrue(ObservationThrottleService.shouldRecord(last, obs("2026-11-09T01:01:00Z", "2501.0")))
    }

    @Test
    fun newAsOfWithSameValueAfterAMinuteIsRecorded() {
        assertTrue(ObservationThrottleService.shouldRecord(last, obs("2026-11-09T01:05:00Z", "2500.0")))
    }

    @Test
    fun olderObservationIsSkipped() {
        assertFalse(ObservationThrottleService.shouldRecord(last, obs("2026-11-09T00:00:00Z", "2400.0")))
    }
}
