package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.ReboundResult
import com.traid.trading.command.domain.vo.ReboundRule
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleSet
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReboundDetectorServiceTest {
    private val sym = Symbol("AAA")
    private val rule = ReboundRule(enabled = true)
    private val d0 = LocalDate.of(2026, 9, 1)

    private fun c(
        i: Int,
        close: Double,
        high: Double = close + 1,
        low: Double = close - 1,
    ) = DailyCandle(
        d0.plusDays(i.toLong()),
        BigDecimal.valueOf(close),
        BigDecimal.valueOf(high),
        BigDecimal.valueOf(low),
        BigDecimal.valueOf(close),
        BigDecimal.valueOf(1000.0),
    )

    private fun series(
        recovery: List<Double> = listOf(70.5, 71.0, 71.5, 72.0, 73.0),
        flatPrice: Double = 100.0,
    ): List<DailyCandle> {
        val flat = (0 until 30).map { c(it, flatPrice) }
        val fall =
            (30 until 45).map { i ->
                val close = 100.0 - 2.0 * (i - 29)
                c(i, close, high = close + 2, low = close - 1)
            }
        val up = recovery.mapIndexed { k, close -> c(45 + k, close) }
        return flat + fall + up
    }

    private fun detect(
        candles: List<DailyCandle>,
        r: ReboundRule = rule,
    ) = ReboundDetectorService.detect(r, sym, Market.US, "AAA Inc", candles)

    private fun reason(result: ReboundResult) = (result as ReboundResult.Rejected).reason

    @Test
    fun aDeepFallThenAConfirmedLowAndABounceIsAHit() {
        val hit = (detect(series()) as ReboundResult.Hit).hit
        assertEquals(LocalDate.of(2026, 10, 20), hit.barDate)
        assertEquals("rebound:AAA:2026-10-20", hit.id)
        assertEquals(100.0, hit.peakClose, 0.001)
        assertEquals(70.0, hit.troughClose, 0.001)
        assertEquals(69.0, hit.swingLow, 0.001)
        assertEquals(73.0, hit.close, 0.001)
        assertEquals(2.643, hit.atr, 0.01)
        assertEquals(71.6, hit.sma, 0.001)
        assertTrue(hit.drawdownAtr >= 4.0)
        assertTrue(hit.bounceAtr >= 1.0)
    }

    @Test
    fun aFallSmallerThanTheAtrMultipleIsNotARebound() {
        assertEquals("drawdown_too_small", reason(detect(series(), rule.copy(minDrawdownAtr = BigDecimal("12")))))
        assertEquals(Rejection.DRAWDOWN_TOO_SMALL, reason(detect(series(), rule.copy(minDrawdownAtr = BigDecimal("12")))))
        val rising = (0 until 50).map { c(it, 100.0 + it) }
        assertEquals(Rejection.DRAWDOWN_TOO_SMALL, reason(detect(rising)))
    }

    @Test
    fun whileStillFallingThereIsNoConfirmedLow() {
        assertEquals("no_confirmed_low", reason(detect(series(recovery = listOf(71.0)))))
        assertEquals(Rejection.NO_CONFIRMED_LOW, reason(detect(series(recovery = emptyList()))))
        assertTrue(reason(detect(series(recovery = listOf(70.5, 71.0, 71.5)))) != Rejection.NO_CONFIRMED_LOW)
    }

    @Test
    fun aBounceSmallerThanTheAtrMultipleIsRejected() {
        assertEquals("bounce_too_small", reason(detect(series(recovery = listOf(70.5, 70.8, 71.0, 71.2, 71.5)))))
    }

    @Test
    fun aCloseNotAboveTheFiveDayAverageIsRejected() {
        assertEquals(Rejection.NOT_ABOVE_SMA, reason(detect(series(recovery = listOf(76.0, 76.0, 76.0, 76.0, 74.0)))))
    }

    @Test
    fun aCloseAtOrAboveTheMidpointIsTooLate() {
        assertEquals("rebound_too_late", reason(detect(series(recovery = listOf(75.0, 80.0, 84.0, 86.0, 88.0)))))
        assertEquals(Rejection.REBOUND_TOO_LATE, reason(detect(series(recovery = listOf(75.0, 80.0, 83.0, 84.0, 85.0)))))
        assertTrue(detect(series(recovery = listOf(75.0, 80.0, 83.0, 84.0, 84.9))) is ReboundResult.Hit)
    }

    @Test
    fun onlyTheLookbackWindowCounts() {
        val old = (0 until 20).map { c(it - 20, 200.0) } + series()
        val inWindow = (detect(old, rule.copy(lookbackBars = 50)) as ReboundResult.Hit).hit
        assertEquals(100.0, inWindow.peakClose, 0.001)
        val wide = (detect(old, rule.copy(lookbackBars = 60)) as ReboundResult.Hit).hit
        assertEquals(200.0, wide.peakClose, 0.001)
    }

    @Test
    fun tooFewBarsIsAShortHistory() {
        assertEquals(Rejection.SHORT_HISTORY, reason(detect(series().takeLast(15))))
        assertEquals(Rejection.SHORT_HISTORY, reason(detect(emptyList())))
    }

    @Test
    fun theLastBarIsWhatCountsSoAFormingBarMustBeLeftOutByTheCaller() {
        val withForming = series() + c(50, 70.5)
        assertTrue(detect(withForming) is ReboundResult.Rejected)
        assertTrue(detect(series()) is ReboundResult.Hit)
    }

    @Test
    fun theRuleDefaultsAreTheProposedValuesAndOff() {
        val d = ReboundRule()
        assertEquals(false, d.enabled)
        assertEquals("entry.rebound", d.id)
        assertEquals(60, d.lookbackBars)
        assertEquals(0, d.minDrawdownAtr.compareTo(BigDecimal("4.0")))
        assertEquals(0, d.minBounceAtr.compareTo(BigDecimal("1.0")))
        assertEquals(5, d.smaDays)
        assertEquals(10, d.maxHoldingTradingDays)
        assertEquals(ExitPolicy.LEVEL, d.exitPolicy)
        assertEquals(false, RuleSet(version = "v", primaryModel = "m").rebound.enabled)
    }

    @Test
    fun outOfRangeValuesAreRefused() {
        listOf<() -> ReboundRule>(
            { ReboundRule(id = " ") },
            { ReboundRule(lookbackBars = 29) },
            { ReboundRule(lookbackBars = 201) },
            { ReboundRule(minDrawdownAtr = BigDecimal.ZERO) },
            { ReboundRule(minDrawdownAtr = BigDecimal("20.1")) },
            { ReboundRule(minBounceAtr = BigDecimal("-1")) },
            { ReboundRule(minBounceAtr = BigDecimal("10.1")) },
            { ReboundRule(smaDays = 1) },
            { ReboundRule(smaDays = 61) },
            { ReboundRule(maxHoldingTradingDays = 0) },
            { ReboundRule(maxHoldingTradingDays = 61) },
            { ReboundRule(lookbackBars = 30, smaDays = 31) },
        ).forEachIndexed { i, make -> assertTrue(runCatching { make() }.isFailure, "case $i") }
    }
}
