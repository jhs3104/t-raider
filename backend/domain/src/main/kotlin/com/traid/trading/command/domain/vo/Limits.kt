package com.traid.trading.command.domain.vo

import java.math.BigDecimal
import java.time.LocalDate

/** 기본값은 ADR-0018이다. 금액은 원화다. */
data class TradingLimits(
    val dailyLossKrw: BigDecimal = BigDecimal("30000"),
    val perSymbolMaxKrw: BigDecimal = BigDecimal("500000"),
    val maxOrdersPerDay: Int = 10,
    val maxHoldings: Int = 5,
    val priceBandPct: BigDecimal = BigDecimal("2"),
) {
    init {
        require(dailyLossKrw.signum() > 0) { "dailyLossKrw" }
        require(perSymbolMaxKrw.signum() > 0) { "perSymbolMaxKrw" }
        require(maxOrdersPerDay >= 1) { "maxOrdersPerDay" }
        require(maxHoldings >= 1) { "maxHoldings" }
        require(priceBandPct.signum() > 0) { "priceBandPct" }
    }
}

data class LimitsState(
    val date: LocalDate,
    val ordersToday: Int,
    val maxOrdersPerDay: Int,
    val realizedPnlKrw: BigDecimal,
    val dailyLossKrw: BigDecimal,
    val holdings: Int,
    val maxHoldings: Int,
    val symbolExposureKrw: BigDecimal?,
    val perSymbolMaxKrw: BigDecimal,
    val buysHalted: Boolean,
    /** 청산·보호 주문만 이 상태로 나간다. */
    val quoteStale: Boolean = false,
    val quoteAgeSeconds: Long? = null,
    /** 청산·보호 주문만 이 상태로 나간다. */
    val fxMissing: Boolean = false,
)

enum class RejectReason {
    KILL_SWITCH,
    INVALID_ORDER,
    PRICE_BAND,
    DAILY_LOSS,
    ORDER_COUNT,
    MAX_HOLDINGS,
    SYMBOL_MAX_AMOUNT,
    SELL_EXCEEDS_POSITION,
    QUOTE_STALE,
}

sealed interface LimitDecision {
    val state: LimitsState

    data class Approved(
        override val state: LimitsState,
    ) : LimitDecision

    data class Rejected(
        val reason: RejectReason,
        val detail: String,
        override val state: LimitsState,
    ) : LimitDecision
}
