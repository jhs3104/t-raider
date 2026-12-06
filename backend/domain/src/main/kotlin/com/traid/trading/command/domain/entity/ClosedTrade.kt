package com.traid.trading.command.domain.entity

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.PaperBook
import java.math.BigDecimal
import java.time.Instant

data class ClosedTrade(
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
    val netPnlKrw: BigDecimal,
)
