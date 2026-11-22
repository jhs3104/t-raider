package com.traid.trading.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * 환율을 전혀 몰라서 원화 금액을 확정하지 못한 체결. 체결(주문, 보유 종목)은 현지 통화로 그대로 기록하고
 * 하루 장부와 거래 기록의 원화 금액만 이 기록으로 미뤄 둔다. 환율을 받으면 한 번만 확정하고 지운다.
 * 아직 확정하지 못한 손실이 있는 동안 신규 매수는 막힌다(한도가 닫힌 쪽으로 실패한다).
 */
data class PendingFxSettlement(
    val fillId: String,
    val symbol: Symbol,
    val market: Market,
    val at: Instant,
    /** 이 체결로 확정한 순손익(현지 통화, 비용 포함). 매수면 0. */
    val realizedNative: BigDecimal,
    /** 이 체결의 수수료(현지 통화). */
    val feeNative: BigDecimal,
    /** 이 체결로 포지션이 닫혔다면 그 거래. netPnlKrw는 아직 원화가 아니라 현지 통화 순손익이다. */
    val closedTrade: ClosedTrade?,
) {
    val ledgerDate: LocalDate get() = TradingDay.of(at)

    /** 아직 확정하지 못한 손실인가. */
    val isLoss: Boolean get() = realizedNative.signum() < 0

    /** 환율로 확정한 원화 거래 기록. */
    fun tradeIn(fx: BigDecimal): ClosedTrade? = closedTrade?.copy(netPnlKrw = closedTrade.netPnlKrw.multiply(fx))

    fun settleInto(
        ledger: DailyLedger,
        fx: BigDecimal,
    ): DailyLedger = ledger.withFill(realizedNative.multiply(fx), feeNative.multiply(fx))
}

interface PendingFxRepository {
    /** 같은 체결 ID는 한 번만 둔다. */
    fun save(pending: PendingFxSettlement)

    fun findAll(): List<PendingFxSettlement>

    fun delete(fillId: String)
}
