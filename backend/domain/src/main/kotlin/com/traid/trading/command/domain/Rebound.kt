package com.traid.trading.command.domain

import com.traid.common.ChartLevels
import com.traid.common.Market
import com.traid.common.SwingKind
import com.traid.common.Symbol
import java.time.LocalDate

/**
 * 반등 신호 하나: 한 종목의 마지막 완결된 일봉([barDate])에서 낸 것. 가격만으로 정한다(AI 판단이 아니다).
 * 주문을 낼 때는 그때의 가격으로 손절과 목표를 다시 계획한다. 손절의 기준은 [swingLow]이고 목표는 [levels]의 저항선이다.
 */
data class ReboundHit(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val barDate: LocalDate,
    /** 신호를 낸 일봉의 종가. */
    val close: Double,
    val atr: Double,
    val sma: Double,
    /** 창 안의 최고 종가와 그 뒤의 최저 종가. */
    val peakClose: Double,
    val troughClose: Double,
    /** 최저 종가 뒤에 확정된 스윙 저점(저가). */
    val swingLow: Double,
    /** 신호 일봉까지 계산한 지지·저항선 가격(전부). */
    val levels: List<Double>,
) {
    /** 같은 신호로 다시 사지 않게 주문에 남기는 ID. */
    val id: String get() = "rebound:${symbol.value}:$barDate"

    /** (최고 종가 - 최저 종가) / ATR. */
    val drawdownAtr: Double get() = (peakClose - troughClose) / atr

    /** (종가 - 저점) / ATR. */
    val bounceAtr: Double get() = (close - swingLow) / atr
}

sealed interface ReboundResult {
    data class Hit(
        val hit: ReboundHit,
    ) : ReboundResult

    data class Rejected(
        val reason: String,
    ) : ReboundResult
}

/**
 * 하락 뒤 반등 탐지 (ADR-0024 2절). 순수 함수다. 입력은 완결된 일봉(오래된 것부터)뿐이고 마지막 봉이 신호를 보는 봉이다. 진행 중인 봉은 넘기지 않는다.
 * 창은 마지막 `lookbackBars`개 봉이다.
 * - 충분히 내렸다: 창 안의 최고 종가(같은 값이면 나중 것)에서 그 뒤 최저 종가까지가 minDrawdownAtr x ATR 이상.
 * - 돌아섰다: 최저 종가를 낸 봉이거나 그 뒤의 봉에 확정된 스윙 저점(좌우 [ChartLevels.DAILY_SWING]봉)이 있고(여럿이면 가장 낮은 것),
 *   마지막 종가가 그 저점 + minBounceAtr x ATR 이상이며 smaDays일 이동평균 위다. 저점은 뒤로 3봉이 지나야 확정되므로 떨어지는 중에는 맞지 않는다.
 * - 너무 늦지 않았다: 마지막 종가가 최고 종가와 최저 종가의 중간보다 아래.
 */
object ReboundDetector {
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
