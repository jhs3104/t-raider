package com.traid.trading.command.domain.entity

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.OrderId
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

data class Position(
    val symbol: Symbol,
    val market: Market,
    val quantity: Int,
    val avgCost: BigDecimal,
    /** 아직 팔지 않은 수량에 해당하는 진입 비용(현지 통화). */
    val entryFee: BigDecimal,
    val openedAt: Instant,
    val entryRuleId: String,
    val entryOrderId: OrderId,
    val initialQuantity: Int = quantity,
    /** 일부 청산으로 이미 확정한 순손익(현지 통화). */
    val realizedNative: BigDecimal = BigDecimal.ZERO,
    /** 이 종목이 따르는 청산 정책. 이 변경 전에 연 종목은 FIXED다. 한 번 정하면 다시 계획하지 않는다. */
    val exitPolicy: ExitPolicy = ExitPolicy.FIXED,
    /** LEVEL 정책의 현재 손절 가격(보호 주문 가격). 올리기만 한다. FIXED면 null. */
    val stopPrice: BigDecimal? = null,
    /** LEVEL 정책의 목표 가격. FIXED면 null. */
    val targetPrice: BigDecimal? = null,
    /** 진입 때의 ATR(추적 손절의 폭 기준). */
    val entryAtr: BigDecimal? = null,
    /** 진입 이후 최고 종가(완결된 일봉). */
    val highestClose: BigDecimal? = null,
    /** 추적 손절이 시작됐다(한 번 시작하면 계속된다). */
    val trailing: Boolean = false,
    /** 이 종목의 최대 보유 거래일. null이면 `exit.maxHoldingTradingDays`를 쓴다(옛 종목). */
    val maxHoldingTradingDays: Int? = null,
) {
    fun openedOn(): LocalDate = MarketSessions.tradingDateOf(market, openedAt)
}
