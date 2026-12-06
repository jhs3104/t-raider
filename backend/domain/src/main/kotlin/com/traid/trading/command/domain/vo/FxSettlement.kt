package com.traid.trading.command.domain.vo

import com.traid.trading.command.domain.entity.PendingFxSettlement
import java.math.BigDecimal
import java.time.Instant

data class FxSettled(
    val book: PaperBook,
    val orderId: OrderId,
    val rate: BigDecimal,
    val rateAt: Instant,
    val settledAt: Instant,
    val realizedKrw: BigDecimal,
    val feeKrw: BigDecimal,
)

data class UnsettledFx(
    val count: Int,
    val lossCount: Int,
) {
    /** 얼마인지 모르는 손실이 있으면 하루 손실 한도를 알 수 없으므로 신규 매수를 막는다(fail closed). */
    val hasLoss: Boolean get() = lossCount > 0

    companion object {
        val NONE = UnsettledFx(0, 0)

        fun of(pending: List<PendingFxSettlement>) = UnsettledFx(pending.size, pending.count { it.isLoss })
    }
}
