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
    val realizedNative: BigDecimal,
    val closed: ClosedOutcome? = null,
) {
    val closedTrade: ClosedTrade? get() = (closed as? ClosedOutcome.Booked)?.trade
}

/** 환율 없이는 ClosedTrade를 만들지 않는다(1로 채우지 않는다). */
sealed interface ClosedOutcome {
    data class Booked(
        val trade: ClosedTrade,
    ) : ClosedOutcome

    data class Pending(
        val trade: UnsettledTrade,
    ) : ClosedOutcome
}

data class UnsettledTrade(
    val book: PaperBook,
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
            book,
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
