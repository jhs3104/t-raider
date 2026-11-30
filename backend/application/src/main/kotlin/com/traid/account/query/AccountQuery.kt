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

    fun indexMembers(): List<Instrument>

    fun ownedSymbols(): Set<Symbol>

    fun instrumentNames(): Map<Symbol, String> {
        val names = linkedMapOf<Symbol, String>()
        indexMembers().forEach { names[it.symbol] = it.name }
        watchlist().forEach { names[it.symbol] = it.name }
        holdings().forEach { names[it.symbol] = it.name }
        return names
    }
}
