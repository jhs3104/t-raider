package com.traid.trading.command.domain.vo

import com.traid.common.Market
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
