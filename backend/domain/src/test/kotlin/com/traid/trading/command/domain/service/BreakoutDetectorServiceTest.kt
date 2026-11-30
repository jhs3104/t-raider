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

/** 합성 일봉에서 돌파 신호를 시험한다. 기준 봉은 100원 근처에서 거의 움직이지 않고, 시험마다 고점과 마지막 봉만 바꾼다. */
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

    /** 39개 기준 봉(고점 [spikes]만 다름) + 마지막 봉. */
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
        // 신호 일봉에서 저항선은 지지선으로 바뀌어 손절 계획에 쓰이는 선 목록에 남는다.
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
        // 110.15 + 0.2 x ATR(2.75) = 110.7: a close of 110.5 is above the level but not far enough.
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
        // 앞의 30봉이 150원이라 60일 이동평균(약 125원)이 마지막 종가 112원보다 높다.
        val high = series(prefix = 30)
        assertEquals(Rejection.NOT_ABOVE_SMA, reason(detect(high, BreakoutRule(enabled = true, smaDays = 60))))
        // 같은 봉이라도 20일 이동평균이면 통과한다.
        assertTrue(detect(high) is BreakoutResult.Hit)
    }

    @Test
    fun `a forming bar is the callers job to leave out and the last bar is what counts`() {
        // 신호 봉 뒤에 진행 중인 봉이 붙으면(종가가 레벨 아래로 되돌아옴) 그 봉이 마지막 봉이 되어 신호가 사라진다.
        // 그래서 호출하는 쪽(스캐너)이 완결된 봉만 넘겨야 하고, 스캐너 시험이 그것을 확인한다.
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
        // 손익비 거름망은 따로 시험한다. 여기서는 추세선 이탈만 본다.
        val s = (detect(broke, BreakoutRule(enabled = true, minRewardRisk = BigDecimal("0.1"))) as BreakoutResult.Hit).hit
        assertEquals(BreakoutKind.TRENDLINE, s.kind)
        assertEquals(122.2, s.levelPrice, 0.5)
    }

    @Test
    fun `a trendline that was already broken on the previous bar is not a new hit`() {
        // 앞 봉(38)이 이미 선 위에서 마감했다.
        val already =
            series(spikes = fallingHighs).dropLast(2) +
                c(38, high = 129.0, low = 101.0, close = 128.0) +
                c(39, high = 130.0, low = 126.0, close = 129.0, volume = 3000.0)
        assertEquals(Rejection.NO_BREAKOUT, reason(detect(already, BreakoutRule(enabled = true, minRewardRisk = BigDecimal("0.1")))))
    }

    @Test
    fun `no hit when the next resistance is too close above the entry`() {
        // 112 바로 위(114)에 저항선이 있다: 손절까지 약 3.6원인데 위로는 2원뿐이라 손익비가 1.5에 못 미친다.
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
