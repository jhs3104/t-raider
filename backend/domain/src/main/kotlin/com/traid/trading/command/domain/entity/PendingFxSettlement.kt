package com.traid.trading.command.domain.entity

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.FxService
import com.traid.trading.command.domain.service.TradingDayService
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.UnsettledTrade
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * 확정 대기: 환율을 전혀 몰라서 원화 금액을 확정하지 못한 체결. 체결(주문, 보유 종목)은 현지 통화로 이미 기록했고
 * 하루 장부와 거래 기록의 원화 금액만 이 기록으로 미뤄 둔다. 환율을 받으면 한 번만 확정하고 지운다.
 * 주문마다 한 줄이다(모의 증권사는 주문 하나에 체결 하나).
 */
data class PendingFxSettlement(
    val orderId: OrderId,
    val symbol: Symbol,
    val market: Market,
    val at: Instant,
    /** 이 체결로 확정한 순손익(현지 통화, 비용 포함). 매수면 0. */
    val realizedNative: BigDecimal,
    /** 이 체결의 수수료(현지 통화). */
    val feeNative: BigDecimal,
    /** 이 체결로 포지션이 닫혔다면 그 거래(원화 순손익은 아직 모른다). */
    val trade: UnsettledTrade?,
) {
    val ledgerDate: LocalDate get() = TradingDayService.of(at)

    /** 아직 확정하지 못한 손실인가. */
    val isLoss: Boolean get() = realizedNative.signum() < 0

    fun settleInto(
        ledger: DailyLedger,
        rate: BigDecimal,
    ): DailyLedger = ledger.withFill(FxService.toKrw(realizedNative, rate), FxService.toKrw(feeNative, rate))
}
