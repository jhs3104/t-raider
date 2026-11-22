package com.traid.trading.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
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
    val ledgerDate: LocalDate get() = TradingDay.of(at)

    /** 아직 확정하지 못한 손실인가. */
    val isLoss: Boolean get() = realizedNative.signum() < 0

    fun settleInto(
        ledger: DailyLedger,
        rate: BigDecimal,
    ): DailyLedger = ledger.withFill(Fx.toKrw(realizedNative, rate), Fx.toKrw(feeNative, rate))
}

/** 확정한 기록. 어떤 환율을 언제 받은 값으로 확정했는지 남긴다. */
data class FxSettled(
    val orderId: OrderId,
    val rate: BigDecimal,
    val rateAt: Instant,
    val settledAt: Instant,
    val realizedKrw: BigDecimal,
    val feeKrw: BigDecimal,
)

/** 확정하지 못한 체결의 요약. 한도 검사와 화면이 쓴다. 장부(DailyLedger)는 이것을 모른다. */
data class UnsettledFx(
    val count: Int,
    val lossCount: Int,
) {
    /** 얼마인지 모르는 손실이 있다. 하루 손실 한도에 닿았는지 알 수 없으므로 신규 매수는 닫힌 쪽으로 실패한다. */
    val hasLoss: Boolean get() = lossCount > 0

    companion object {
        val NONE = UnsettledFx(0, 0)

        fun of(pending: List<PendingFxSettlement>) = UnsettledFx(pending.size, pending.count { it.isLoss })
    }
}

interface PendingFxRepository {
    /** 같은 주문의 줄이 이미 있으면 실패한다(덮어쓰지 않는다). */
    fun save(pending: PendingFxSettlement)

    fun findAll(): List<PendingFxSettlement>

    /** 지운다. 정확히 한 줄이 지워졌을 때만 true다. 동시에 확정하려는 둘 중 하나만 true를 받는다. */
    fun take(orderId: OrderId): Boolean

    fun recordSettled(settled: FxSettled)

    fun unsettled(): UnsettledFx = UnsettledFx.of(findAll())
}
