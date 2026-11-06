package com.traid.account.query

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant

data class HoldingView(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val quantity: BigDecimal,
    val averagePrice: BigDecimal,
    val lastPrice: BigDecimal,
    /** 소수 비율. 0.0084 = 0.84%. */
    val profitRate: BigDecimal,
)

data class WatchlistView(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val addedAt: Instant,
)

interface AccountQuery {
    fun holdings(): List<HoldingView>

    fun watchlist(): List<WatchlistView>

    fun universe(): List<Instrument>

    fun ownedSymbols(): Set<Symbol>
}
