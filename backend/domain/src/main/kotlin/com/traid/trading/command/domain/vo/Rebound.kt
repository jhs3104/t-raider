package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.LocalDate

/** 가격만으로 낸 신호다(AI 판단이 아니다). 주문할 때는 그때의 가격으로 손절과 목표를 다시 계획한다. */
data class ReboundHit(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val barDate: LocalDate,
    val close: Double,
    val atr: Double,
    val sma: Double,
    val peakClose: Double,
    val troughClose: Double,
    val swingLow: Double,
    val levels: List<Double>,
) {
    val id: String get() = "rebound:${symbol.value}:$barDate"

    val drawdownAtr: Double get() = (peakClose - troughClose) / atr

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
