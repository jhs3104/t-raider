package com.traid.trading.command.domain.vo

import java.math.BigDecimal
import java.time.LocalDate

/** 시장 추세 관문(설계 4절)이 한 시장에 내린 결정. 닫혀 있으면 그 시장의 신규 매수는 없다. [reason]은 닫힌 이유다. */
data class MarketTrendDecision(
    val open: Boolean,
    val reason: String?,
    val barDate: LocalDate?,
    val close: BigDecimal?,
    val sma: BigDecimal?,
) {
    init {
        require(open == (reason == null)) { "a closed market trend decision needs a reason, an open one none" }
    }

    companion object {
        /** 결정이 없을 때(지수 종가를 읽지 못함) 쓴다. */
        fun unknown(): MarketTrendDecision = MarketTrendDecision(false, Rejection.MARKET_TREND_UNKNOWN, null, null, null)
    }
}
