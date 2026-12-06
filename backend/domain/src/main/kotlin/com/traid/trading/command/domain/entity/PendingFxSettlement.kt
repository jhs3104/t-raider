package com.traid.trading.command.domain.entity

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.FxService
import com.traid.trading.command.domain.service.TradingDayService
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.UnsettledTrade
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 환율을 몰라 원화 금액을 확정하지 못한 체결. 환율을 받으면 한 번만 확정하고 지운다. */
data class PendingFxSettlement(
    val book: PaperBook,
    val orderId: OrderId,
    val symbol: Symbol,
    val market: Market,
    val at: Instant,
    val realizedNative: BigDecimal,
    val feeNative: BigDecimal,
    val trade: UnsettledTrade?,
) {
    val ledgerDate: LocalDate get() = TradingDayService.of(at)

    val isLoss: Boolean get() = realizedNative.signum() < 0

    fun settleInto(
        ledger: DailyLedger,
        rate: BigDecimal,
    ): DailyLedger = ledger.withFill(FxService.toKrw(realizedNative, rate), FxService.toKrw(feeNative, rate))
}
