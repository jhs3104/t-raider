package com.traid.market.command.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class ChartLevelsTest {
    private val t0 = Instant.parse("2026-01-01T00:00:00Z")

    private fun bar(
        i: Int,
        high: Double,
        low: Double,
        close: Double = (high + low) / 2,
        volume: Double = 100.0,
    ) = Bar(t0.plusSeconds(i * 86_400L), close, high, low, close, volume)

    private fun pv(
        i: Int,
        p: Double,
        k: SwingKind,
    ) = Pivot(i, t0.plusSeconds(i * 86_400L), p, k)

    /** 고점 = 저점 + 2인 단순한 봉. */
    private fun fromLows(lows: List<Double>) = lows.mapIndexed { i, l -> bar(i, l + 2, l) }

    private val risingLows = listOf(20.0, 18.0, 16.0, 14.0, 16.0, 18.0, 20.0, 18.0, 16.0, 15.0, 17.0, 19.0, 21.0, 23.0, 25.0, 27.0)

    @Test
    fun `finds swing high and low with n bars each side`() {
        val bars = fromLows(listOf(10.0, 11.0, 12.0, 9.0, 12.0, 13.0, 14.0, 15.0, 14.0, 13.0, 12.0, 13.0))
        val pivots = ChartLevels.pivots(bars, 3)
        assertEquals(listOf(3), pivots.filter { it.kind == SwingKind.LOW }.map { it.index })
        assertEquals(listOf(7), pivots.filter { it.kind == SwingKind.HIGH }.map { it.index })
    }

    @Test
    fun `a flat top is one pivot not two`() {
        val highs = listOf(5.0, 6.0, 7.0, 9.0, 9.0, 7.0, 6.0, 5.0)
        val bars = highs.mapIndexed { i, h -> bar(i, h, h - 1) }
        assertEquals(1, ChartLevels.pivots(bars, 2).count { it.kind == SwingKind.HIGH })
    }

    @Test
    fun `no pivots when too few bars and empty input gives empty result`() {
        assertTrue(ChartLevels.pivots(fromLows(listOf(1.0, 2.0, 3.0)), 3).isEmpty())
        assertEquals(ChartLevelsResult(emptyList(), emptyList(), null), ChartLevels.compute(emptyList(), 3))
    }

    @Test
    fun `atr is null with too few bars and tolerance falls back to one percent`() {
        val bars = fromLows(List(10) { 100.0 })
        assertNull(ChartLevels.atr(bars))
        assertEquals(bars.last().close * 0.01, ChartLevels.tolerance(bars), 1e-9)
    }

    @Test
    fun `atr is the mean true range of the last 14 bars`() {
        val bars = fromLows(List(20) { 100.0 })
        assertEquals(2.0, ChartLevels.atr(bars)!!, 1e-9)
        assertEquals(1.2, ChartLevels.tolerance(bars), 1e-9)
    }

    @Test
    fun `clusters nearby pivots and ranks by touches then splits around last close`() {
        val bars = List(30) { bar(it, 101.0, 99.0, close = 100.0) }
        val pivots =
            listOf(
                pv(2, 110.0, SwingKind.HIGH),
                pv(10, 110.4, SwingKind.HIGH),
                pv(20, 109.8, SwingKind.HIGH),
                pv(5, 95.0, SwingKind.LOW),
                pv(15, 95.3, SwingKind.LOW),
                pv(25, 120.0, SwingKind.HIGH),
                pv(26, 80.0, SwingKind.LOW),
            )
        val levels = ChartLevels.levels(bars, pivots, 1.0)
        val resistance = levels.filter { it.kind == LevelKind.RESISTANCE }
        assertEquals(listOf(3, 1), resistance.map { it.touches })
        assertEquals(110.07, resistance.first().price, 0.01)
        assertEquals(t0.plusSeconds(2 * 86_400L), resistance.first().firstTouch)
        assertEquals(t0.plusSeconds(20 * 86_400L), resistance.first().lastTouch)
        assertEquals(listOf(2, 1), levels.filter { it.kind == LevelKind.SUPPORT }.map { it.touches })
    }

    @Test
    fun `keeps at most three levels per side`() {
        val bars = List(30) { bar(it, 101.0, 99.0, close = 100.0) }
        val pivots = (1..6).map { pv(it, 110.0 + it * 10, SwingKind.HIGH) }
        assertEquals(3, ChartLevels.levels(bars, pivots, 1.0).size)
    }

    @Test
    fun `accepts rising line through recent swing lows and reports not broken`() {
        val bars = fromLows(risingLows)
        val pivots = ChartLevels.pivots(bars, 3)
        val line = ChartLevels.trendLine(bars, pivots, SwingKind.LOW, 1.0)
        assertNotNull(line)
        assertEquals(TrendDirection.RISING, line!!.direction)
        assertEquals(14.0, line.from.price, 1e-9)
        assertEquals(15.0, line.to.price, 1e-9)
        assertEquals(1.0 / 6, line.slope, 1e-9)
        assertEquals(bars.last().time, line.last.time)
        assertFalse(line.broken)
    }

    @Test
    fun `rejects a rising line that later closes keep violating`() {
        val lows = listOf(20.0, 18.0, 16.0, 14.0, 16.0, 18.0, 20.0, 18.0, 16.0, 15.0, 12.0, 10.0, 9.0, 9.0, 9.0, 9.0)
        val bars = fromLows(lows)
        assertNull(ChartLevels.trendLine(bars, ChartLevels.pivots(bars, 3), SwingKind.LOW, 0.5))
    }

    @Test
    fun `flags a break when only the last close falls through the line`() {
        val bars = fromLows(risingLows).toMutableList()
        bars[bars.lastIndex] = bar(bars.lastIndex, 20.0, 10.0, close = 10.0)
        val pivots = listOf(pv(3, 14.0, SwingKind.LOW), pv(9, 15.0, SwingKind.LOW))
        val line = ChartLevels.trendLine(bars, pivots, SwingKind.LOW, 1.0)
        assertNotNull(line)
        assertTrue(line!!.broken)
    }

    @Test
    fun `falling line through swing highs and no line when highs rise`() {
        val highs = listOf(29.0, 28.0, 26.0, 30.0, 26.0, 24.0, 22.0, 24.0, 26.0, 24.0, 22.0, 20.0, 18.0, 17.0)
        val bars = highs.mapIndexed { i, h -> bar(i, h, h - 2) }
        val line = ChartLevels.trendLine(bars, ChartLevels.pivots(bars, 3), SwingKind.HIGH, 1.5)
        assertNotNull(line)
        assertEquals(TrendDirection.FALLING, line!!.direction)
        val rising = listOf(1.0, 2.0, 3.0, 6.0, 3.0, 2.0, 3.0, 4.0, 8.0, 4.0, 3.0, 2.0).mapIndexed { i, h -> bar(i, h, h - 1) }
        assertNull(ChartLevels.trendLine(rising, ChartLevels.pivots(rising, 2), SwingKind.HIGH, 0.5))
    }

    @Test
    fun `summary has distances atr and volume ratio`() {
        val bars =
            List(30) { i ->
                bar(
                    i,
                    if (i % 10 ==
                        5
                    ) {
                        102.0
                    } else {
                        110.0
                    },
                    if (i % 10 == 5) 90.0 else 98.0,
                    close = 100.0,
                    volume = if (i == 29) 300.0 else 100.0,
                )
            }
        val s = ChartLevels.compute(bars, 3).summary!!
        assertEquals(100.0, s.lastClose, 1e-9)
        assertNotNull(s.atr)
        assertEquals(300.0 / ((19 * 100.0 + 300.0) / 20), s.volumeRatio!!, 1e-9)
    }
}
