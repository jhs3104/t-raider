package com.traid.trading.command.domain

import java.math.BigDecimal
import java.math.MathContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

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

/** 하루 장부. 날짜는 서울 기준이다. */
data class DailyLedger(
    val date: LocalDate,
    /** 확정한 순손익(원). 비용을 뺀 값. */
    val realizedPnlKrw: BigDecimal = BigDecimal.ZERO,
    val ordersSubmitted: Int = 0,
    val feesKrw: BigDecimal = BigDecimal.ZERO,
) {
    fun withOrderSubmitted(): DailyLedger = copy(ordersSubmitted = ordersSubmitted + 1)

    fun withFill(
        realizedKrw: BigDecimal,
        feeKrw: BigDecimal,
    ): DailyLedger = copy(realizedPnlKrw = realizedPnlKrw.add(realizedKrw), feesKrw = feesKrw.add(feeKrw))

    companion object {
        private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

        fun dateOf(at: Instant): LocalDate = at.atZone(SEOUL).toLocalDate()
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
    val symbolExposureKrw: BigDecimal,
    val perSymbolMaxKrw: BigDecimal,
    /** 한도에 닿아 오늘 신규 매수를 멈춘 상태. */
    val buysHalted: Boolean,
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

/**
 * 한도 검사. 순수 함수다. 모든 주문이 여기를 지난다.
 * 한도에 닿으면 신규 매수만 막고 청산(매도)은 계속 허용한다. 지정가만 낸다.
 */
object LimitCheck {
    private val HUNDRED = BigDecimal(100)

    fun check(
        intent: OrderIntent,
        portfolio: Portfolio,
        ledger: DailyLedger,
        limits: TradingLimits,
    ): LimitDecision {
        val state = stateOf(intent, portfolio, ledger, limits)

        fun reject(
            reason: RejectReason,
            detail: String,
        ): LimitDecision = LimitDecision.Rejected(reason, detail, state)

        if (intent.quantity < 1 || intent.limitPrice.signum() <= 0 || intent.lastPrice.signum() <= 0) {
            return reject(RejectReason.INVALID_ORDER, "quantity and limit price must be positive (limit orders only)")
        }
        // 보호 주문의 발동 가격은 일부러 현재가에서 멀다. 지정가 주문만 가격 범위를 본다.
        if (intent.kind != OrderKind.PROTECTIVE_STOP) {
            val deviation =
                intent.limitPrice
                    .subtract(intent.lastPrice)
                    .abs()
                    .multiply(HUNDRED)
                    .divide(intent.lastPrice, MathContext.DECIMAL64)
            if (deviation > limits.priceBandPct) {
                return reject(
                    RejectReason.PRICE_BAND,
                    "limit ${intent.limitPrice} is ${deviation.toPlainString()}% from last ${intent.lastPrice}",
                )
            }
        }
        if (intent.side == Side.SELL) {
            val held = portfolio.position(intent.symbol)?.quantity ?: 0
            if (intent.quantity > held) {
                return reject(RejectReason.SELL_EXCEEDS_POSITION, "sell ${intent.quantity} > held $held")
            }
            return LimitDecision.Approved(state)
        }
        if (ledger.realizedPnlKrw <= limits.dailyLossKrw.negate()) {
            return reject(RejectReason.DAILY_LOSS, "realized ${ledger.realizedPnlKrw} reached -${limits.dailyLossKrw}")
        }
        if (ledger.ordersSubmitted >= limits.maxOrdersPerDay) {
            return reject(RejectReason.ORDER_COUNT, "${ledger.ordersSubmitted} orders today")
        }
        val isNewHolding = portfolio.position(intent.symbol) == null && intent.symbol !in portfolio.openBuySymbols
        if (isNewHolding && state.holdings >= limits.maxHoldings) {
            return reject(RejectReason.MAX_HOLDINGS, "${state.holdings} holdings")
        }
        if (state.symbolExposureKrw.add(intent.notionalKrw) > limits.perSymbolMaxKrw) {
            return reject(
                RejectReason.SYMBOL_MAX_AMOUNT,
                "exposure ${state.symbolExposureKrw} + ${intent.notionalKrw} > ${limits.perSymbolMaxKrw}",
            )
        }
        return LimitDecision.Approved(state)
    }

    fun stateOf(
        intent: OrderIntent,
        portfolio: Portfolio,
        ledger: DailyLedger,
        limits: TradingLimits,
    ): LimitsState {
        val existing = portfolio.position(intent.symbol)
        val fx =
            if (intent.quantity > 0 && intent.limitPrice.signum() > 0) {
                intent.notionalKrw.divide(intent.limitPrice.multiply(BigDecimal(intent.quantity)), MathContext.DECIMAL64)
            } else {
                BigDecimal.ONE
            }
        val exposure = existing?.let { it.avgCost.multiply(BigDecimal(it.quantity)).multiply(fx) } ?: BigDecimal.ZERO
        val heldSymbols = portfolio.positions.map { it.symbol }.toSet()
        val holdings = (heldSymbols + portfolio.openBuySymbols).size
        val halted =
            ledger.realizedPnlKrw <= limits.dailyLossKrw.negate() ||
                ledger.ordersSubmitted >= limits.maxOrdersPerDay
        return LimitsState(
            date = ledger.date,
            ordersToday = ledger.ordersSubmitted,
            maxOrdersPerDay = limits.maxOrdersPerDay,
            realizedPnlKrw = ledger.realizedPnlKrw,
            dailyLossKrw = limits.dailyLossKrw,
            holdings = holdings,
            maxHoldings = limits.maxHoldings,
            symbolExposureKrw = exposure,
            perSymbolMaxKrw = limits.perSymbolMaxKrw,
            buysHalted = halted,
        )
    }
}
