package com.traid.trading.command.domain

import com.traid.common.Market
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

/**
 * 매매일. 서울 시각 08:00에 바뀐다(서울 날짜 of (시각 - 8시간)). 국내 정규장(09:00~15:30)과 미국 정규장(서울 22:30~06:00,
 * 서머타임 23:30~06:30)이 모두 한 매매일 안에 들어가서, 하루 손실 한도와 주문 횟수가 장 도중에 초기화되지 않는다.
 * 장부, 한도, 조회 모두 이 정의를 쓴다.
 */
object TradingDay {
    private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    private val ROLLOVER: java.time.Duration = java.time.Duration.ofHours(8)

    fun of(at: Instant): LocalDate = at.minus(ROLLOVER).atZone(SEOUL).toLocalDate()
}

/** 하루 장부. 날짜는 [TradingDay] 기준이다. */
data class DailyLedger(
    val date: LocalDate,
    /** 확정한 순손익(원). 비용을 뺀 값. */
    val realizedPnlKrw: BigDecimal = BigDecimal.ZERO,
    val ordersSubmitted: Int = 0,
    val feesKrw: BigDecimal = BigDecimal.ZERO,
) {
    /** 확정한 손익으로 하루 손실 한도에 닿았는가. 확정하지 못한 손실은 [LimitCheck]가 [UnsettledFx]로 따로 본다. */
    fun dailyLossReached(limits: TradingLimits): Boolean = realizedPnlKrw <= limits.dailyLossKrw.negate()

    /** 하루 손실이나 주문 횟수 한도에 닿았는가(확정한 손익만 본다). */
    fun buysHalted(limits: TradingLimits): Boolean = dailyLossReached(limits) || ordersSubmitted >= limits.maxOrdersPerDay

    fun withOrderSubmitted(): DailyLedger = copy(ordersSubmitted = ordersSubmitted + 1)

    fun withFill(
        realizedKrw: BigDecimal,
        feeKrw: BigDecimal,
    ): DailyLedger = copy(realizedPnlKrw = realizedPnlKrw.add(realizedKrw), feesKrw = feesKrw.add(feeKrw))

    companion object {
        fun dateOf(at: Instant): LocalDate = TradingDay.of(at)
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
        /** 원화 환율(국내 1). 호출하는 쪽이 주문 순간에 새로 구한 값이다. 금액은 여기서 직접 계산한다. 모르면 null(매수는 거절). */
        fx: BigDecimal?,
        /** 환율을 몰라서 원화로 확정하지 못한 체결. 손실이 있으면 한도에 닿았는지 알 수 없으므로 매수는 거절한다. */
        unsettled: UnsettledFx,
    ): LimitDecision {
        val state = stateOf(intent, portfolio, ledger, limits, fx, unsettled)
        val notionalKrw = fx?.let { intent.limitPrice.multiply(BigDecimal(intent.quantity)).multiply(it) }

        fun reject(
            reason: RejectReason,
            detail: String,
        ): LimitDecision = LimitDecision.Rejected(reason, detail, state)

        if (intent.quantity < 1 || intent.limitPrice.signum() <= 0 || intent.lastPrice.signum() <= 0) {
            return reject(RejectReason.INVALID_ORDER, "quantity and limit price must be positive (limit orders only)")
        }
        intent.kindSideProblem()?.let { return reject(RejectReason.INVALID_ORDER, it) }
        // 가격 범위는 모든 주문에 적용한다. 보호 주문만 예외다: 발동 가격은 일부러 현재가에서 멀다.
        if (intent.kind != OrderKind.PROTECTIVE) {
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
            val held = portfolio.position(intent.market, intent.symbol)?.quantity ?: 0
            if (intent.quantity > held) {
                return reject(RejectReason.SELL_EXCEEDS_POSITION, "sell ${intent.quantity} > held $held")
            }
            return LimitDecision.Approved(state)
        }
        if (notionalKrw == null || state.symbolExposureKrw == null) {
            return reject(RejectReason.INVALID_ORDER, "exchange rate is missing: cannot check the amount of a buy")
        }
        if (unsettled.hasLoss) {
            return reject(RejectReason.DAILY_LOSS, "a loss is not yet converted to KRW (exchange rate was unavailable): buys are halted")
        }
        if (ledger.dailyLossReached(limits)) {
            return reject(RejectReason.DAILY_LOSS, "realized ${ledger.realizedPnlKrw} reached -${limits.dailyLossKrw}")
        }
        if (ledger.ordersSubmitted >= limits.maxOrdersPerDay) {
            return reject(RejectReason.ORDER_COUNT, "${ledger.ordersSubmitted} orders today")
        }
        val isNewHolding = portfolio.position(intent.market, intent.symbol) == null && !portfolio.hasOpenBuy(intent.market, intent.symbol)
        if (isNewHolding && state.holdings >= limits.maxHoldings) {
            return reject(RejectReason.MAX_HOLDINGS, "${state.holdings} holdings")
        }
        if (state.symbolExposureKrw.add(notionalKrw) > limits.perSymbolMaxKrw) {
            return reject(
                RejectReason.SYMBOL_MAX_AMOUNT,
                "exposure ${state.symbolExposureKrw} + $notionalKrw > ${limits.perSymbolMaxKrw}",
            )
        }
        return LimitDecision.Approved(state)
    }

    /** 오늘 신규 매수가 막혔는가: 한도(확정한 손익, 주문 횟수)에 닿았거나 확정하지 못한 손실이 있다. */
    fun buysHalted(
        ledger: DailyLedger,
        limits: TradingLimits,
        unsettled: UnsettledFx,
    ): Boolean = ledger.buysHalted(limits) || unsettled.hasLoss

    /** 보유 종목 수. 보유 중인 종목과 진입 주문이 살아 있는 종목을 합친다. 화면과 주문 기록이 같은 숫자를 쓴다. */
    fun holdingsCount(portfolio: Portfolio): Int {
        // 보유 행은 저장된 코드마다 센다(다른 모양의 옛 행이 둘 있어도 하나로 줄이지 않는다). 진입 주문만 살아 있는 종목은 보유 행과 같은 종목이면 센 것으로 본다.
        val held = portfolio.positions.map { it.symbol }.toSet()
        val orderOnly =
            portfolio.openBuySymbols
                .filter { s ->
                    val market = SymbolForm.parseAny(s.value)?.first ?: Market.inferFrom(s.value)
                    s !in held && portfolio.positions.none { it.market == market && SymbolForm.same(market, it.symbol, s) }
                }.toSet()
        return held.size + orderOnly.size
    }

    fun stateOf(
        intent: OrderIntent,
        portfolio: Portfolio,
        ledger: DailyLedger,
        limits: TradingLimits,
        fx: BigDecimal?,
        unsettled: UnsettledFx,
    ): LimitsState {
        val existing = portfolio.position(intent.market, intent.symbol)
        // 투입 금액 = 보유분 + 아직 체결되지 않은 같은 종목 매수 주문.
        val held = existing?.let { it.avgCost.multiply(BigDecimal(it.quantity)) } ?: BigDecimal.ZERO
        val pending = portfolio.pendingBuy(intent.market, intent.symbol)
        val exposure = fx?.let { held.add(pending).multiply(it) }
        val holdings = holdingsCount(portfolio)
        val halted = buysHalted(ledger, limits, unsettled)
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
            fxMissing = fx == null,
        )
    }
}
