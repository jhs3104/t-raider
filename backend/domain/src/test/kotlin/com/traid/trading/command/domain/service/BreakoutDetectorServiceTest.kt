package com.traid.trading.command.domain.service

import com.traid.common.ChartLevels
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.BreakoutKind
import com.traid.trading.command.domain.vo.BreakoutResult
import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.LevelExitRules
import com.traid.trading.command.domain.vo.Rejection
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BreakoutDetectorServiceTest {
    private val sym = Symbol("AAA")
    private val rule = BreakoutRule(enabled = true)
    private val exits = LevelExitRules()
    private val d0 = LocalDate.of(2026, 9, 1)

    private fun c(
        i: Int,
        high: Double = 101.0,
        low: Double = 99.0,
        close: Double = 100.0,
        volume: Double = 1000.0,
    ) = DailyCandle(
        d0.plusDays(i.toLong()),
        BigDecimal.valueOf(close),
        BigDecimal.valueOf(high),
        BigDecimal.valueOf(low),
        BigDecimal.valueOf(close),
        BigDecimal.valueOf(volume),
    )

    private fun series(
        spikes: Map<Int, Double> = mapOf(10 to 110.0, 20 to 110.3),
        last: DailyCandle = c(39, high = 112.5, low = 100.5, close = 112.0, volume = 3000.0),
        prefix: Int = 0,
        prefixPrice: Double = 150.0,
    ): List<DailyCandle> {
        val pre = (0 until prefix).map { c(it - prefix, high = prefixPrice + 1, low = prefixPrice - 1, close = prefixPrice) }
        val body = (0 until 39).map { i -> spikes[i]?.let { c(i, high = it) } ?: c(i) }
        return pre + body + last
    }

    private val fallingHighs = mapOf(5 to 160.0, 14 to 150.0, 23 to 140.0)

    private fun detect(
        candles: List<DailyCandle>,
        r: BreakoutRule = rule,
    ) = BreakoutDetectorService.detect(r, exits, sym, Market.US, "AAA Inc", candles)

    private fun reason(result: BreakoutResult) = (result as BreakoutResult.Rejected).reason

    @Test
    fun `a close above a twice touched resistance on volume is a hit`() {
        val result = detect(series())
        val s = (result as BreakoutResult.Hit).hit
        assertEquals(BreakoutKind.RESISTANCE, s.kind)
        assertEquals(2, s.touches)
        assertEquals(110.15, s.levelPrice, 0.01)
        assertEquals(LocalDate.of(2026, 10, 10), s.barDate)
        assertTrue(s.volumeRatio >= 1.5)
        assertEquals("breakout:AAA:2026-10-10", s.id)
        assertTrue(s.levels.any { kotlin.math.abs(it - 110.15) < 0.01 })
    }

    @Test
    fun `the broken level is computed without the hit bar`() {
        val candles = series()
        val withBar = ChartLevels.compute(candles.map { it.toBar() }, ChartLevels.DAILY_SWING)
        val prior = ChartLevels.compute(candles.dropLast(1).map { it.toBar() }, ChartLevels.DAILY_SWING)
        assertTrue(withBar.levels.none { it.kind == com.traid.common.LevelKind.RESISTANCE && kotlin.math.abs(it.price - 110.15) < 0.01 })
        assertTrue(prior.levels.any { it.kind == com.traid.common.LevelKind.RESISTANCE && kotlin.math.abs(it.price - 110.15) < 0.01 })
    }

    @Test
    fun `no hit when the close does not clear the level by the atr margin`() {
        val weak = series(last = c(39, high = 111.0, low = 100.5, close = 110.5, volume = 3000.0))
        assertEquals(Rejection.NO_BREAKOUT, reason(detect(weak)))
    }

    @Test
    fun `no hit when the volume is too low`() {
        val quiet = series(last = c(39, high = 112.5, low = 100.5, close = 112.0, volume = 1000.0))
        assertEquals(Rejection.LOW_VOLUME, reason(detect(quiet)))
    }

    @Test
    fun `no hit when the level was touched fewer times than required`() {
        assertEquals(Rejection.NO_BREAKOUT, reason(detect(series(spikes = mapOf(10 to 110.0)))))
    }

    @Test
    fun `no hit below the moving average`() {
        val high = series(prefix = 30)
        assertEquals(Rejection.NOT_ABOVE_SMA, reason(detect(high, BreakoutRule(enabled = true, smaDays = 60))))
        assertTrue(detect(high) is BreakoutResult.Hit)
    }

    @Test
    fun `a forming bar is the callers job to leave out and the last bar is what counts`() {
        val withForming = series() + c(40, high = 112.0, low = 100.0, close = 100.5, volume = 300.0)
        assertTrue(detect(withForming) is BreakoutResult.Rejected)
        assertTrue(detect(series()) is BreakoutResult.Hit)
    }

    @Test
    fun `too few bars is a short history`() {
        assertEquals(Rejection.SHORT_HISTORY, reason(detect(series().takeLast(15))))
    }

    @Test
    fun `a close above a falling trendline that breaks on this bar is a hit`() {
        val broke = series(spikes = fallingHighs, last = c(39, high = 129.0, low = 101.0, close = 128.0, volume = 3000.0))
        val s = (detect(broke, BreakoutRule(enabled = true, minRewardRisk = BigDecimal("0.1"))) as BreakoutResult.Hit).hit
        assertEquals(BreakoutKind.TRENDLINE, s.kind)
        assertEquals(122.2, s.levelPrice, 0.5)
    }

    @Test
    fun `a trendline that was already broken on the previous bar is not a new hit`() {
        val already =
            series(spikes = fallingHighs).dropLast(2) +
                c(38, high = 129.0, low = 101.0, close = 128.0) +
                c(39, high = 130.0, low = 126.0, close = 129.0, volume = 3000.0)
        assertEquals(Rejection.NO_BREAKOUT, reason(detect(already, BreakoutRule(enabled = true, minRewardRisk = BigDecimal("0.1")))))
    }

    @Test
    fun `no hit when the next resistance is too close above the entry`() {
        val crowded = series(spikes = mapOf(10 to 110.0, 20 to 110.3, 30 to 114.0))
        assertEquals(Rejection.NO_ROOM, reason(detect(crowded)))
    }

    @Test
    fun `no resistance above lets the room filter pass`() {
        val s = (detect(series()) as BreakoutResult.Hit).hit
        val plan = LevelPlannerService.plan(exits, Market.US, BigDecimal.valueOf(s.close), s.atr, s.levels)
        assertEquals(null, plan.rewardRisk)
        assertTrue(LevelPlannerService.hasRoom(plan, rule))
    }
}
