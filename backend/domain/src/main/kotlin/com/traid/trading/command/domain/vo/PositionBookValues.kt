package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.ClosedTrade
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.service.FxService
import java.math.BigDecimal
import java.time.Instant

data class PositionChange(
    val position: Position?,
    /** 이번 체결로 확정한 순손익(현지 통화, 비용 포함). 매수면 0. */
    val realizedNative: BigDecimal,
    /** 포지션이 닫혔으면 그 결과. 환율이 있으면 [ClosedOutcome.Booked], 몰랐으면 [ClosedOutcome.Pending]이다. */
    val closed: ClosedOutcome? = null,
) {
    /** 환율로 원화를 확정한 거래. 환율을 몰랐으면 null이다. */
    val closedTrade: ClosedTrade? get() = (closed as? ClosedOutcome.Booked)?.trade
}

/** 닫힌 거래의 원화 확정 여부. 환율 없이는 [ClosedTrade]를 만들지 않는다(1로 채우지 않는다). */
sealed interface ClosedOutcome {
    data class Booked(
        val trade: ClosedTrade,
    ) : ClosedOutcome

    data class Pending(
        val trade: UnsettledTrade,
    ) : ClosedOutcome
}

/** 환율을 몰라서 원화 순손익을 아직 모르는 닫힌 거래. 순손익은 현지 통화다. */
data class UnsettledTrade(
    val symbol: Symbol,
    val market: Market,
    val quantity: Int,
    val entryPrice: BigDecimal,
    val exitPrice: BigDecimal,
    val entryAt: Instant,
    val exitAt: Instant,
    val entryRuleId: String,
    val exitRuleId: String,
    val netPnlNative: BigDecimal,
) {
    fun settle(rate: BigDecimal): ClosedTrade =
        ClosedTrade(
            symbol,
            market,
            quantity,
            entryPrice,
            exitPrice,
            entryAt,
            exitAt,
            entryRuleId,
            exitRuleId,
            FxService.toKrw(netPnlNative, rate),
        )
}
