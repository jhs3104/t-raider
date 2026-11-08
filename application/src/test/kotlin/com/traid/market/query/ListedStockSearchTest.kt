package com.traid.market.query

import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ListedStockSearchTest {
    private val stocks =
        listOf(
            ListedStockView(Symbol("005930"), "삼성전자", Market.KR),
            ListedStockView(Symbol("005935"), "삼성전자우", Market.KR),
            ListedStockView(Symbol("000660"), "SK하이닉스", Market.KR),
            ListedStockView(Symbol("006400"), "삼성SDI", Market.KR),
            ListedStockView(Symbol("NVDA"), "엔비디아", Market.US),
            ListedStockView(Symbol("AAPL"), "애플", Market.US),
        )

    private fun codes(
        q: String,
        limit: Int = 10,
    ) = ListedStockSearch.rank(stocks, q, limit).map { it.symbol.value }

    @Test
    fun findsByPartOfName() = assertEquals(listOf("000660"), codes("하이닉스"))

    @Test
    fun exactNameBeatsPrefixAndShorterFirst() = assertEquals(listOf("005930", "005935"), codes("삼성전자"))

    @Test
    fun prefixOrdersByLengthThenCode() = assertEquals(listOf("005930", "005935", "006400"), codes("삼성"))

    @Test
    fun codeAndTickerIgnoreCase() {
        assertEquals(listOf("NVDA"), codes("nvda"))
        assertEquals(listOf("005930"), codes("005930"))
    }

    @Test
    fun ignoresSpacesAndHonorsLimit() {
        assertEquals(listOf("000660"), codes("sk 하이닉스"))
        assertEquals(1, codes("삼성", limit = 1).size)
        assertTrue(codes("  ").isEmpty())
    }
}
