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

/**
 * 하락 뒤 반등 탐지 (ADR-0024 2절). 순수 함수다. 입력은 완결된 일봉(오래된 것부터)뿐이고 마지막 봉이 신호를 보는 봉이다. 진행 중인 봉은 넘기지 않는다.
 * 창은 마지막 `lookbackBars`개 봉이다.
 * - 충분히 내렸다: 창 안의 최고 종가(같은 값이면 나중 것)에서 그 뒤 최저 종가까지가 minDrawdownAtr x ATR 이상.
 * - 돌아섰다: 최저 종가를 낸 봉이거나 그 뒤의 봉에 확정된 스윙 저점(좌우 [ChartLevels.DAILY_SWING]봉)이 있고(여럿이면 가장 낮은 것),
 *   마지막 종가가 그 저점 + minBounceAtr x ATR 이상이며 smaDays일 이동평균 위다. 저점은 뒤로 3봉이 지나야 확정되므로 떨어지는 중에는 맞지 않는다.
 * - 너무 늦지 않았다: 마지막 종가가 최고 종가와 최저 종가의 중간보다 아래.
 */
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

        // 충분히 내렸다.
        val peakClose = bars.maxOf { it.close }
        val peak = bars.indexOfLast { it.close == peakClose }
        if (peak == bars.lastIndex) return ReboundResult.Rejected(Rejection.DRAWDOWN_TOO_SMALL)
        val after = (peak + 1..bars.lastIndex)
        val troughClose = after.minOf { bars[it].close }
        val trough = after.last { bars[it].close == troughClose }
        if (peakClose - troughClose < rule.minDrawdownAtr.toDouble() * atr) return ReboundResult.Rejected(Rejection.DRAWDOWN_TOO_SMALL)

        // 돌아섰다.
        val low =
            ChartLevels
                .pivots(bars, ChartLevels.DAILY_SWING)
                .filter { it.kind == SwingKind.LOW && it.index >= trough }
                .minWithOrNull(compareBy({ it.price }, { -it.index }))
                ?: return ReboundResult.Rejected(Rejection.NO_CONFIRMED_LOW)
        if (last.close < low.price + rule.minBounceAtr.toDouble() * atr) return ReboundResult.Rejected(Rejection.BOUNCE_TOO_SMALL)
        val sma = bars.takeLast(rule.smaDays).map { it.close }.average()
        if (last.close <= sma) return ReboundResult.Rejected(Rejection.NOT_ABOVE_SMA)

        // 너무 늦지 않았다.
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
