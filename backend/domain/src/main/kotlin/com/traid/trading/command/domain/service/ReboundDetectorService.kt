package com.traid.trading.command.domain.service

import com.traid.common.ChartLevels
import com.traid.common.Market
import com.traid.common.SwingKind
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.ReboundResult
import com.traid.trading.command.domain.vo.ReboundRule
import com.traid.trading.command.domain.vo.Rejection

/** 하락 뒤 반등 탐지(ADR-0024 2절). 완결된 일봉만 받는다. 진행 중인 봉은 넘기지 않는다. */
object ReboundDetectorService {
    fun detect(
        rule: ReboundRule,
        symbol: Symbol,
        market: Market,
        name: String,
        candles: List<DailyCandle>,
    ): ReboundResult {
        val window = candles.takeLast(rule.lookbackBars)
        val minBars = maxOf(rule.smaDays, ChartLevels.ATR_PERIOD + 2 * ChartLevels.DAILY_SWING + 1)
        if (window.size < minBars) return ReboundResult.Rejected(Rejection.SHORT_HISTORY)
        val bars = window.map { it.toBar() }
        val last = bars.last()
        val full = ChartLevels.compute(bars, ChartLevels.DAILY_SWING)
        val atr = full.summary?.atr?.takeIf { it > 0.0 } ?: return ReboundResult.Rejected(Rejection.SHORT_HISTORY)

        val peakClose = bars.maxOf { it.close }
        val peak = bars.indexOfLast { it.close == peakClose }
        if (peak == bars.lastIndex) return ReboundResult.Rejected(Rejection.DRAWDOWN_TOO_SMALL)
        val after = (peak + 1..bars.lastIndex)
        val troughClose = after.minOf { bars[it].close }
        val trough = after.last { bars[it].close == troughClose }
        if (peakClose - troughClose < rule.minDrawdownAtr.toDouble() * atr) return ReboundResult.Rejected(Rejection.DRAWDOWN_TOO_SMALL)

        val low =
            ChartLevels
                .pivots(bars, ChartLevels.DAILY_SWING)
                .filter { it.kind == SwingKind.LOW && it.index >= trough }
                .minWithOrNull(compareBy({ it.price }, { -it.index }))
                ?: return ReboundResult.Rejected(Rejection.NO_CONFIRMED_LOW)
        if (last.close < low.price + rule.minBounceAtr.toDouble() * atr) return ReboundResult.Rejected(Rejection.BOUNCE_TOO_SMALL)
        val sma = bars.takeLast(rule.smaDays).map { it.close }.average()
        if (last.close <= sma) return ReboundResult.Rejected(Rejection.NOT_ABOVE_SMA)

        if (last.close >= (peakClose + troughClose) / 2) return ReboundResult.Rejected(Rejection.REBOUND_TOO_LATE)

        return ReboundResult.Hit(
            ReboundHit(
                symbol = symbol,
                market = market,
                name = name,
                barDate = window.last().date,
                close = last.close,
                atr = atr,
                sma = sma,
                peakClose = peakClose,
                troughClose = troughClose,
                swingLow = low.price,
                levels = full.levels.map { it.price },
            ),
        )
    }
}
