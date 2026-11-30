package com.traid.market.query

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol

data class ListedStockView(
    val symbol: Symbol,
    val name: String,
    val market: Market,
    val exchange: Exchange? = null,
)

fun interface StockNameLookup {
    fun lookup(symbols: Collection<Symbol>): Map<Symbol, String>

    companion object {
        val NONE = StockNameLookup { emptyMap() }
    }
}

interface ListedStockQuery {
    fun all(): List<ListedStockView>

    fun names(): Map<Symbol, String> = all().associate { it.symbol to it.name }

    fun exchangeOf(
        symbol: Symbol,
        market: Market,
    ): Exchange? = all().firstOrNull { it.symbol == symbol && it.market == market }?.exchange

    fun search(
        text: String,
        limit: Int,
    ): List<ListedStockView>
}

object ListedStockSearch {
    fun rank(
        stocks: List<ListedStockView>,
        text: String,
        limit: Int,
    ): List<ListedStockView> {
        val q = normalize(text)
        if (q.isEmpty() || limit <= 0) return emptyList()
        return stocks
            .mapNotNull { s -> score(s, q)?.let { s to it } }
            .sortedWith(compareBy({ it.second }, { it.first.name.length }, { it.first.market.ordinal }, { it.first.symbol.value }))
            .take(limit)
            .map { it.first }
    }

    private fun score(
        s: ListedStockView,
        q: String,
    ): Int? {
        val code = s.symbol.value.uppercase()
        val name = normalize(s.name)
        return when {
            code == q -> EXACT_CODE
            name == q -> EXACT_NAME
            name.startsWith(q) -> NAME_PREFIX
            code.startsWith(q) -> CODE_PREFIX
            name.contains(q) -> NAME_CONTAINS
            else -> null
        }
    }

    private fun normalize(raw: String) = raw.filterNot { it.isWhitespace() }.uppercase()

    private const val EXACT_CODE = 0
    private const val EXACT_NAME = 1
    private const val NAME_PREFIX = 2
    private const val CODE_PREFIX = 3
    private const val NAME_CONTAINS = 4
}

fun ListedStockQuery.namesWithAccount(accountNames: Map<Symbol, String>): Map<Symbol, String> =
    names() + accountNames.filterValues { it.isNotBlank() }
