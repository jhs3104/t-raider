package com.traid.trading.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.math.MathContext
import java.time.Instant

/** 청산을 마친 거래 1건. 백테스트와 모의 운용의 집계 단위다. */
data class ClosedTrade(
    val symbol: Symbol,
    val market: Market,
    val quantity: Int,
    val entryPrice: BigDecimal,
    val exitPrice: BigDecimal,
    val entryAt: Instant,
    val exitAt: Instant,
    val entryRuleId: String,
    val exitRuleId: String,
    /** 비용을 뺀 순손익(원). */
    val netPnlKrw: BigDecimal,
)

data class PositionChange(
    val position: Position?,
    /** 이번 체결로 확정한 순손익(현지 통화, 비용 포함). 매수면 0. */
    val realizedNative: BigDecimal,
    /** 포지션이 닫혔으면 그 결과. 환율이 있으면 [ClosedOutcome.Booked], 몰랐으면 [ClosedOutcome.Pending]이다. */
    val closed: ClosedOutcome? = null,
) {
    /** 환율로 원화를 확정한 거래. 환율을 몰랐으면 null이다. */
    val closedTrade: ClosedTrade? get() = (closed as? ClosedOutcome.Booked)?.trade
}

/** 닫힌 거래의 원화 확정 여부. 환율 없이는 [ClosedTrade]를 만들지 않는다(1로 채우지 않는다). */
sealed interface ClosedOutcome {
    data class Booked(
        val trade: ClosedTrade,
    ) : ClosedOutcome

    data class Pending(
        val trade: UnsettledTrade,
    ) : ClosedOutcome
}

/** 환율을 몰라서 원화 순손익을 아직 모르는 닫힌 거래. 순손익은 현지 통화다. */
data class UnsettledTrade(
    val symbol: Symbol,
    val market: Market,
    val quantity: Int,
    val entryPrice: BigDecimal,
    val exitPrice: BigDecimal,
    val entryAt: Instant,
    val exitAt: Instant,
    val entryRuleId: String,
    val exitRuleId: String,
    val netPnlNative: BigDecimal,
) {
    fun settle(rate: BigDecimal): ClosedTrade =
        ClosedTrade(symbol, market, quantity, entryPrice, exitPrice, entryAt, exitAt, entryRuleId, exitRuleId, Fx.toKrw(netPnlNative, rate))
}

/**
 * 새 보유 종목에 진입 주문이 남긴 청산 계획을 옮긴다. 주문 기록에 정책이 없으면 옛 고정 규칙(FIXED)이다.
 * 한 번 옮긴 계획은 다시 정하지 않는다(추적 손절만 손절을 올린다).
 */
private fun Position.withPlanFrom(order: Order): Position {
    val v = order.inputSnapshot.values

    fun decimal(key: String) = v[key]?.let { runCatching { BigDecimal(it) }.getOrNull() }
    val policy = v[PlanKeys.EXIT_POLICY]?.let { runCatching { ExitPolicy.valueOf(it) }.getOrNull() } ?: ExitPolicy.FIXED
    val holding = v[PlanKeys.MAX_HOLDING]?.toIntOrNull()
    if (policy == ExitPolicy.FIXED) return copy(maxHoldingTradingDays = holding)
    val stop = decimal(PlanKeys.STOP_PRICE)
    val atr = decimal(PlanKeys.ATR)
    // 계획이 덜 갖춰진 LEVEL 주문은 정책 없이 옛 규칙으로 둔다(손절 없는 보유 종목이 생기지 않게).
    if (stop == null || atr == null) return copy(maxHoldingTradingDays = holding)
    return copy(
        exitPolicy = ExitPolicy.LEVEL,
        stopPrice = stop,
        targetPrice = decimal(PlanKeys.TARGET_PRICE),
        entryAtr = atr,
        highestClose = avgCost,
        maxHoldingTradingDays = holding,
    )
}

/** 체결을 보유 종목에 반영하는 순수 함수. */
object PositionBook {
    fun apply(
        current: Position?,
        order: Order,
        fill: Fill,
        /** 원화 환율(국내 1). 모르면 null이고 원화 금액은 미룬다. */
        fx: BigDecimal?,
    ): PositionChange =
        when (fill.side) {
            Side.BUY -> buy(current, order, fill)
            Side.SELL -> sell(checkNotNull(current) { "sell fill without position: ${fill.symbol}" }, order, fill, fx)
        }

    private fun buy(
        current: Position?,
        order: Order,
        fill: Fill,
    ): PositionChange {
        val qty = fill.quantity
        val position =
            if (current == null) {
                Position(
                    symbol = fill.symbol,
                    market = fill.market,
                    quantity = qty,
                    avgCost = fill.price,
                    entryFee = fill.fee,
                    openedAt = fill.at,
                    entryRuleId = order.ruleId,
                    entryOrderId = order.id,
                ).withPlanFrom(order)
            } else {
                val total = current.quantity + qty
                val cost = current.avgCost.multiply(BigDecimal(current.quantity)).add(fill.price.multiply(BigDecimal(qty)))
                current.copy(
                    quantity = total,
                    avgCost = cost.divide(BigDecimal(total), MathContext.DECIMAL64),
                    entryFee = current.entryFee.add(fill.fee),
                    initialQuantity = current.initialQuantity + qty,
                )
            }
        return PositionChange(position, BigDecimal.ZERO, null)
    }

    private fun sell(
        current: Position,
        order: Order,
        fill: Fill,
        fx: BigDecimal?,
    ): PositionChange {
        check(fill.quantity <= current.quantity) { "sell ${fill.quantity} > held ${current.quantity} (${fill.symbol})" }
        val qty = BigDecimal(fill.quantity)
        val held = BigDecimal(current.quantity)
        val entryFeeShare = current.entryFee.multiply(qty).divide(held, MathContext.DECIMAL64)
        val pnl =
            fill.price
                .subtract(current.avgCost)
                .multiply(qty)
                .subtract(fill.fee)
                .subtract(entryFeeShare)
        val remaining = current.quantity - fill.quantity
        val totalNative = current.realizedNative.add(pnl)
        if (remaining > 0) {
            val next =
                current.copy(
                    quantity = remaining,
                    entryFee = current.entryFee.subtract(entryFeeShare),
                    realizedNative = totalNative,
                )
            return PositionChange(next, pnl, null)
        }
        val closed =
            if (fx != null) {
                ClosedOutcome.Booked(
                    ClosedTrade(
                        current.symbol,
                        current.market,
                        current.initialQuantity,
                        current.avgCost,
                        fill.price,
                        current.openedAt,
                        fill.at,
                        current.entryRuleId,
                        order.ruleId,
                        Fx.toKrw(totalNative, fx),
                    ),
                )
            } else {
                ClosedOutcome.Pending(
                    UnsettledTrade(
                        current.symbol,
                        current.market,
                        current.initialQuantity,
                        current.avgCost,
                        fill.price,
                        current.openedAt,
                        fill.at,
                        current.entryRuleId,
                        order.ruleId,
                        totalNative,
                    ),
                )
            }
        return PositionChange(null, pnl, closed)
    }
}
