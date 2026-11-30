package com.traid.trading.command.domain.entity

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant

/** 청산을 마친 거래 1건. 백테스트와 모의 운용의 집계 단위다. */
data class ClosedTrade(
    val symbol: Symbol,
    val market: Market,
    val quantity: Int,
    val entryPrice: BigDecimal,
    val exitPrice: BigDecimal,
    val entryAt: Instant,
    val exitAt: Instant,
    val entryRuleId: String,
    val exitRuleId: String,
    /** 비용을 뺀 순손익(원). */
    val netPnlKrw: BigDecimal,
)
