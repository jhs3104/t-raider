package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.entity.ClosedTrade
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.ClosedOutcome
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.Fill
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.PositionChange
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.UnsettledTrade
import java.math.BigDecimal
import java.math.MathContext

/** 한 번 옮긴 계획은 다시 정하지 않는다(추적 손절만 손절을 올린다). */
private fun Position.withPlanFrom(order: Order): Position {
    val v = order.inputSnapshot.values

    fun decimal(key: String) = v[key]?.let { runCatching { BigDecimal(it) }.getOrNull() }
    val policy = v[PlanKeys.EXIT_POLICY]?.let { runCatching { ExitPolicy.valueOf(it) }.getOrNull() } ?: ExitPolicy.FIXED
    val holding = v[PlanKeys.MAX_HOLDING]?.toIntOrNull()
    if (policy == ExitPolicy.FIXED) return copy(maxHoldingTradingDays = holding)
    val stop = decimal(PlanKeys.STOP_PRICE)
    val atr = decimal(PlanKeys.ATR)
    // 손절 없는 보유 종목이 생기지 않게, 계획이 덜 갖춰진 LEVEL 주문은 옛 고정 규칙으로 둔다.
    // TEAM 주문은 ATR 없이 울타리의 손절만 갖는다. entryAtr가 없으면 추적 손절(TrailingStopService)도 돌지 않는다(ADR-0037 6절).
    if (stop == null || (atr == null && order.book != PaperBook.TEAM)) return copy(maxHoldingTradingDays = holding)
    return copy(
        exitPolicy = ExitPolicy.LEVEL,
        stopPrice = stop,
        targetPrice = decimal(PlanKeys.TARGET_PRICE),
        entryAtr = atr,
        highestClose = avgCost,
        maxHoldingTradingDays = holding,
    )
}

object PositionBookService {
    fun apply(
        current: Position?,
        order: Order,
        fill: Fill,
        /** 모르면 null이고 원화 금액은 미룬다. */
        fx: BigDecimal?,
    ): PositionChange {
        require(
            current == null || current.book == order.book,
        ) { "${order.book} fill ${fill.fillId} cannot change a ${current?.book} position" }
        return when (fill.side) {
            Side.BUY -> buy(current, order, fill)
            Side.SELL -> sell(checkNotNull(current) { "sell fill without position: ${fill.symbol}" }, order, fill, fx)
        }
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
                    book = order.book,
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
                        current.book,
                        current.symbol,
                        current.market,
                        current.initialQuantity,
                        current.avgCost,
                        fill.price,
                        current.openedAt,
                        fill.at,
                        current.entryRuleId,
                        order.ruleId,
                        FxService.toKrw(totalNative, fx),
                    ),
                )
            } else {
                ClosedOutcome.Pending(
                    UnsettledTrade(
                        current.book,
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
