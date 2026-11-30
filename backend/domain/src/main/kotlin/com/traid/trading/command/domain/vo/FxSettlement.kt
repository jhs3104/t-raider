package com.traid.trading.command.domain.vo

import com.traid.trading.command.domain.entity.PendingFxSettlement
import java.math.BigDecimal
import java.time.Instant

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
