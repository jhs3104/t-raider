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
    val closedTrade: ClosedTrade?,
    /** 환율을 몰라서 원화로 바꾸지 못했다. true면 [closedTrade]의 netPnlKrw는 아직 현지 통화 순손익이다. */
    val fxPending: Boolean = false,
)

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
                )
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
        val trade =
            ClosedTrade(
                symbol = current.symbol,
                market = current.market,
                quantity = current.initialQuantity,
                entryPrice = current.avgCost,
                exitPrice = fill.price,
                entryAt = current.openedAt,
                exitAt = fill.at,
                entryRuleId = current.entryRuleId,
                exitRuleId = order.ruleId,
                netPnlKrw = totalNative.multiply(fx ?: BigDecimal.ONE),
            )
        return PositionChange(null, pnl, trade, fxPending = fx == null)
    }
}
