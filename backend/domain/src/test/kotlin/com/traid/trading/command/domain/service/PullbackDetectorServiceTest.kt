package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.LevelExitRules
import com.traid.trading.command.domain.vo.PullbackResult
import com.traid.trading.command.domain.vo.PullbackRule
import com.traid.trading.command.domain.vo.Rejection
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 일봉은 손으로 만든 합성 데이터다. 75봉 동안 하루 1씩 올라 174에서 고점을 찍고 눌렸다가 마지막 봉에서 다시 오른다. */
class PullbackDetectorServiceTest {
    private val sym = Symbol("AAA")
    private val rule = PullbackRule(enabled = true)
    private val exits = LevelExitRules()
    private val d0 = LocalDate.of(2026, 6, 1)

    private val rise = (0 until 75).map { 100.0 + it }
    private val dip = listOf(173.0, 172.0, 171.0, 170.0, 169.0, 168.0, 167.0, 166.0, 165.0, 164.0, 163.0, 163.0, 163.0, 163.0)

    private fun candles(
        closes: List<Double>,
        lows: Map<Int, Double> = emptyMap(),
    ): List<DailyCandle> =
        closes.mapIndexed { i, close ->
            val open = if (i == 0) close else closes[i - 1]
            DailyCandle(
                d0.plusDays(i.toLong()),
                BigDecimal.valueOf(open),
                BigDecimal.valueOf(maxOf(open, close) + 1),
                BigDecimal.valueOf(lows[i] ?: (minOf(open, close) - 1)),
                BigDecimal.valueOf(close),
                BigDecimal.valueOf(1000.0),
            )
        }

    private fun detect(
        closes: List<Double>,
        r: PullbackRule = rule,
        lows: Map<Int, Double> = emptyMap(),
    ) = PullbackDetectorService.detect(r, exits, sym, Market.US, "AAA Inc", candles(closes, lows))

    private fun reason(result: PullbackResult) = (result as PullbackResult.Rejected).reason

    @Test
    fun anUptrendThatPulledBackToTheTwentyDayAverageAndResumesIsAHit() {
        val hit = (detect(rise + dip + 166.0) as PullbackResult.Hit).hit
        assertEquals(d0.plusDays(89), hit.barDate)
        assertEquals("pullback:AAA:${d0.plusDays(89)}", hit.id)
        assertEquals(166.0, hit.close, 0.001)
        assertEquals(174.0, hit.peakClose, 0.001)
        assertEquals(163.0, hit.pullbackLowClose, 0.001)
        assertEquals(162.0, hit.pullbackLow, 0.001)
        assertTrue(hit.close > hit.trendSma && hit.pullbackSma > hit.trendSma)
        assertTrue(hit.close > hit.resumeSma)
        assertTrue(hit.pullbackAtr >= 2.0, "pulled back ${hit.pullbackAtr} ATR")
    }

    @Test
    fun theStopIsBelowThePullbackLowAndTheTargetIsTheNextResistance() {
        val hit = (detect(rise + dip + 166.0) as PullbackResult.Hit).hit
        val plan = LevelPlannerService.pullbackPlan(exits, rule, hit, BigDecimal("166"))!!
        assertEquals(0, plan.supportUsed!!.compareTo(BigDecimal("162")), "the support is the pullback low")
        assertTrue(plan.stop < BigDecimal("162"))
        assertTrue(plan.target > BigDecimal("166"))
        assertTrue(plan.rewardRisk == null || plan.rewardRisk!! >= BigDecimal("1.5"))
        assertEquals(null, LevelPlannerService.pullbackPlan(exits, rule, hit, BigDecimal("162")), "at or below the pullback low")
    }

    @Test
    fun aMarketBelowItsSixtyDayAverageIsNotInAnUptrend() {
        val falling = (0 until 90).map { 200.0 - it }
        assertEquals(Rejection.NOT_IN_UPTREND, reason(detect(falling)))
        assertEquals("not_in_uptrend", reason(detect(falling)))
    }

    @Test
    fun aDipSmallerThanTwoAtrIsNotAPullback() {
        assertEquals(Rejection.NOT_PULLED_BACK, reason(detect(rise + dip + 166.0, rule.copy(minPullbackAtr = BigDecimal("8")))))
        assertEquals("not_pulled_back", reason(detect((0 until 90).map { 100.0 + it })), "a new high on the last bar")
    }

    @Test
    fun aPullbackWhoseLowestCloseFellBelowTheSixtyDayAverageIsTooDeep() {
        val deep = rise + listOf(170.0, 165.0, 160.0, 155.0, 150.0, 145.0, 150.0, 155.0, 158.0, 160.0, 161.0, 162.0, 163.0, 163.0) + 166.0
        assertEquals(Rejection.PULLBACK_TOO_DEEP, reason(detect(deep)))
    }

    @Test
    fun withoutALowNearTheTwentyDayAverageInTheLastFiveBarsThereIsNoTouch() {
        val steep = (0 until 84).map { 100.0 + 2 * it } + listOf(263.0, 260.0, 257.0, 256.0, 256.0, 260.0)
        val lows = mapOf(87 to 256.0, 88 to 256.0, 89 to 258.0)
        assertEquals(Rejection.NO_SMA_TOUCH, reason(detect(steep, lows = lows)))
        val touched = detect(steep, rule.copy(minRewardRisk = BigDecimal("0.1")), lows = lows + (88 to 255.0))
        assertTrue(touched is PullbackResult.Hit, "one low just under the band is a touch: $touched")
    }

    @Test
    fun aLastCloseNotAboveThePreviousHighIsNotResuming() {
        assertEquals(Rejection.NOT_RESUMING, reason(detect(rise + dip + 163.5)))
        assertEquals("not_resuming", reason(detect(rise + dip + 164.0)), "equal to the previous high is not above it")
    }

    @Test
    fun aTargetTooCloseForTheRewardRiskIsNoRoom() {
        assertEquals(Rejection.NO_ROOM, reason(detect(rise + dip + 166.0, rule.copy(minRewardRisk = BigDecimal("5")))))
    }

    @Test
    fun tooFewBarsIsAShortHistory() {
        assertEquals(Rejection.SHORT_HISTORY, reason(detect((rise + dip + 166.0).takeLast(70))))
        assertEquals(Rejection.SHORT_HISTORY, reason(detect(emptyList())))
    }

    @Test
    fun onlyTheLookbackWindowIsRead() {
        val older = (0 until 50).map { 500.0 } + rise + dip + 166.0
        assertTrue(detect(older) is PullbackResult.Hit, "bars before the 90-bar window do not count")
    }
}
