package com.traid.trading.command.domain.service

import com.traid.common.ChartLevels
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.LevelExitRules
import com.traid.trading.command.domain.vo.PullbackHit
import com.traid.trading.command.domain.vo.PullbackResult
import com.traid.trading.command.domain.vo.PullbackRule
import com.traid.trading.command.domain.vo.Rejection
import java.math.BigDecimal

/**
 * 눌림목 탐지(ADR-0033, 설계 3.1). 완결된 일봉만 받는다. 진행 중인 봉은 넘기지 않는다.
 * 눌린 구간은 최근 [PullbackRule.highLookbackBars]봉의 최고 종가 다음 봉부터 마지막 봉까지다.
 * 20일선 닿기와 너무 깊지 않은지는 그 봉 시점의 이동평균으로 본다. ATR은 마지막 봉의 값이다.
 */
object PullbackDetectorService {
    fun detect(
        rule: PullbackRule,
        exits: LevelExitRules,
        symbol: Symbol,
        market: Market,
        name: String,
        candles: List<DailyCandle>,
    ): PullbackResult {
        val window = candles.takeLast(rule.lookbackBars)
        if (window.size < rule.minBars) return PullbackResult.Rejected(Rejection.SHORT_HISTORY)
        val bars = window.map { it.toBar() }
        val closes = bars.map { it.close }
        val last = bars.lastIndex
        val full = ChartLevels.compute(bars, ChartLevels.DAILY_SWING)
        val atr = full.summary?.atr?.takeIf { it > 0.0 } ?: return PullbackResult.Rejected(Rejection.SHORT_HISTORY)

        fun sma(
            end: Int,
            days: Int,
        ): Double = closes.subList(end - days + 1, end + 1).average()

        val close = closes[last]
        val trendSma = sma(last, rule.trendSmaDays)
        val pullbackSma = sma(last, rule.pullbackSmaDays)
        if (close <= trendSma || pullbackSma <= trendSma) return PullbackResult.Rejected(Rejection.NOT_IN_UPTREND)

        val recent = (last - rule.highLookbackBars + 1)..last
        val peakClose = recent.maxOf { closes[it] }
        val peak = recent.last { closes[it] == peakClose }
        if (peak == last) return PullbackResult.Rejected(Rejection.NOT_PULLED_BACK)
        val during = (peak + 1)..last
        val lowClose = during.minOf { closes[it] }
        val lowAt = during.last { closes[it] == lowClose }
        if (peakClose - lowClose < rule.minPullbackAtr.toDouble() * atr) return PullbackResult.Rejected(Rejection.NOT_PULLED_BACK)
        // 60일선 아래로 내려간 종가가 있으면 눌림이 아니라 추세가 꺾인 것이다(설계 3.1).
        if (lowClose < sma(lowAt, rule.trendSmaDays)) return PullbackResult.Rejected(Rejection.PULLBACK_TOO_DEEP)

        val band = rule.touchAtr.toDouble() * atr
        val touched = ((last - rule.touchLookbackBars + 1)..last).any { bars[it].low < sma(it, rule.pullbackSmaDays) + band }
        if (!touched) return PullbackResult.Rejected(Rejection.NO_SMA_TOUCH)

        val resumeSma = sma(last, rule.resumeSmaDays)
        if (close <= bars[last - 1].high || close <= resumeSma) return PullbackResult.Rejected(Rejection.NOT_RESUMING)

        val hit =
            PullbackHit(
                symbol = symbol,
                market = market,
                name = name,
                barDate = window.last().date,
                close = close,
                atr = atr,
                trendSma = trendSma,
                pullbackSma = pullbackSma,
                resumeSma = resumeSma,
                peakClose = peakClose,
                pullbackLowClose = lowClose,
                pullbackLow = during.minOf { bars[it].low },
                levels = full.levels.map { it.price },
            )
        LevelPlannerService.pullbackPlan(exits, rule, hit, BigDecimal.valueOf(close)) ?: return PullbackResult.Rejected(Rejection.NO_ROOM)
        return PullbackResult.Hit(hit)
    }
}
