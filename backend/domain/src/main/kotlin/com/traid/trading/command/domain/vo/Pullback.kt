package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.LocalDate

/** 가격만으로 낸 신호다(AI 판단이 아니다). 주문할 때는 그때의 가격으로 손절과 목표를 다시 계획한다. */
data class PullbackHit(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val barDate: LocalDate,
    val close: Double,
    val atr: Double,
    val trendSma: Double,
    val pullbackSma: Double,
    val resumeSma: Double,
    val peakClose: Double,
    val pullbackLowClose: Double,
    /** 눌린 동안의 최저가. 손절은 이 아래다. */
    val pullbackLow: Double,
    val levels: List<Double>,
) {
    val id: String get() = "pullback:${symbol.value}:$barDate"

    val pullbackAtr: Double get() = (peakClose - pullbackLowClose) / atr
}

sealed interface PullbackResult {
    data class Hit(
        val hit: PullbackHit,
    ) : PullbackResult

    data class Rejected(
        val reason: String,
    ) : PullbackResult
}
