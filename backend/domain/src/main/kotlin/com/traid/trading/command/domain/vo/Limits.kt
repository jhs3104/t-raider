package com.traid.trading.command.domain.vo

import java.math.BigDecimal
import java.time.LocalDate

/** 한도. 기본값은 ADR-0018이고 사용자가 바꿀 수 있다. 금액은 원화다. */
data class TradingLimits(
    val dailyLossKrw: BigDecimal = BigDecimal("30000"),
    val perSymbolMaxKrw: BigDecimal = BigDecimal("500000"),
    val maxOrdersPerDay: Int = 10,
    val maxHoldings: Int = 5,
    /** 지정가가 마지막 가격에서 이 퍼센트보다 더 벗어나면 거절. */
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

/** 주문을 결정한 순간의 한도 사용 상태. 주문마다 남긴다. */
data class LimitsState(
    val date: LocalDate,
    val ordersToday: Int,
    val maxOrdersPerDay: Int,
    val realizedPnlKrw: BigDecimal,
    val dailyLossKrw: BigDecimal,
    val holdings: Int,
    val maxHoldings: Int,
    /** 이 종목의 현재 투입 금액(원)과 한도. */
    val symbolExposureKrw: BigDecimal?,
    val perSymbolMaxKrw: BigDecimal,
    /** 한도에 닿아 오늘 신규 매수를 멈춘 상태. */
    val buysHalted: Boolean,
    /** 주문 순간의 시세가 기준보다 오래됐거나 없었다(청산·보호 주문만 이 상태로 나간다). */
    val quoteStale: Boolean = false,
    val quoteAgeSeconds: Long? = null,
    /** 환율을 몰라서 원화 금액(symbolExposureKrw)을 채우지 못했다(청산·보호 주문만 이 상태로 나간다). */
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
