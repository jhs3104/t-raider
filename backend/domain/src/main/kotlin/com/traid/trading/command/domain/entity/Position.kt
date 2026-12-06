package com.traid.trading.command.domain.entity

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.PaperBook
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

data class Position(
    val book: PaperBook,
    val symbol: Symbol,
    val market: Market,
    val quantity: Int,
    val avgCost: BigDecimal,
    val entryFee: BigDecimal,
    val openedAt: Instant,
    val entryRuleId: String,
    val entryOrderId: OrderId,
    val initialQuantity: Int = quantity,
    val realizedNative: BigDecimal = BigDecimal.ZERO,
    /** 이 변경 전에 연 종목은 FIXED다. 한 번 정하면 다시 계획하지 않는다. */
    val exitPolicy: ExitPolicy = ExitPolicy.FIXED,
    /** LEVEL 정책의 손절 가격(보호 주문 가격). 올리기만 한다. */
    val stopPrice: BigDecimal? = null,
    val targetPrice: BigDecimal? = null,
    val entryAtr: BigDecimal? = null,
    val highestClose: BigDecimal? = null,
    /** 한 번 시작하면 계속된다. */
    val trailing: Boolean = false,
    val maxHoldingTradingDays: Int? = null,
) {
    fun openedOn(): LocalDate = MarketSessions.tradingDateOf(market, openedAt)
}
