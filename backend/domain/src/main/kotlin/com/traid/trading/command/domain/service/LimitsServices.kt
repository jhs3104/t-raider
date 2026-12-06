package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.vo.LimitDecision
import com.traid.trading.command.domain.vo.LimitsState
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.RejectReason
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.UnsettledFx
import java.math.BigDecimal
import java.math.MathContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 서울 08:00에 바뀐다. 국내와 미국 정규장이 한 매매일 안에 들어가서 하루 한도가 장 도중에 초기화되지 않는다. */
object TradingDayService {
    private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    private val ROLLOVER: java.time.Duration = java.time.Duration.ofHours(8)

    fun of(at: Instant): LocalDate = at.minus(ROLLOVER).atZone(SEOUL).toLocalDate()
}

/** 모든 주문이 여기를 지난다. 한도에 닿으면 신규 매수만 막고 청산은 계속 허용한다. 한도는 주문의 장부 안에서만 센다(ADR-0037). */
object LimitCheckService {
    private val HUNDRED = BigDecimal(100)

    fun check(
        intent: OrderIntent,
        portfolio: Portfolio,
        ledger: DailyLedger,
        limits: TradingLimits,
        /** 주문 순간에 새로 구한 환율. 모르면 null이고 매수는 거절한다. */
        fx: BigDecimal?,
        /** 손실이 있으면 한도에 닿았는지 알 수 없으므로 매수는 거절한다. */
        unsettled: UnsettledFx,
    ): LimitDecision {
        val state = stateOf(intent, portfolio, ledger, limits, fx, unsettled)
        val notionalKrw = fx?.let { intent.limitPrice.multiply(BigDecimal(intent.quantity)).multiply(it) }

        fun reject(
            reason: RejectReason,
            detail: String,
        ): LimitDecision = LimitDecision.Rejected(reason, detail, state)

        if (portfolio.book != intent.book || ledger.book != intent.book) {
            return reject(
                RejectReason.INVALID_ORDER,
                "book mismatch: ${intent.book} order checked against ${portfolio.book} holdings and ${ledger.book} ledger",
            )
        }
        if (intent.quantity < 1 || intent.limitPrice.signum() <= 0 || intent.lastPrice.signum() <= 0) {
            return reject(RejectReason.INVALID_ORDER, "quantity and limit price must be positive (limit orders only)")
        }
        intent.kindSideProblem()?.let { return reject(RejectReason.INVALID_ORDER, it) }
        // 보호 주문은 가격 범위 검사에서 뺀다. 발동 가격은 일부러 현재가에서 멀다.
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

    fun buysHalted(
        ledger: DailyLedger,
        limits: TradingLimits,
        unsettled: UnsettledFx,
    ): Boolean = ledger.buysHalted(limits) || unsettled.hasLoss

    fun holdingsCount(portfolio: Portfolio): Int {
        val held = portfolio.positions.map { it.symbol }.toSet()
        val orderOnly =
            portfolio.openBuySymbols
                .filter { s ->
                    val market = Symbol.parseAny(s.value)?.first ?: Market.inferFrom(s.value)
                    s !in held && portfolio.positions.none { it.market == market && Symbol.same(market, it.symbol, s) }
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
