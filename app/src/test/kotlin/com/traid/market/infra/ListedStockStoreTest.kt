package com.traid.market.infra

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.domain.ListedStock
import com.traid.market.infra.persistence.ListedStockStore
import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Instant
import kotlin.test.assertEquals

class ListedStockStoreTest : DbTest() {
    @Autowired lateinit var store: ListedStockStore

    private val at = Instant.parse("2026-11-08T22:30:00Z")

    @Test
    fun replacesOneMarketAndSearchesByName() {
        store.replace(Market.US, listOf(ListedStock(Symbol("NVDA"), "엔비디아", Market.US)), at)
        store.replace(
            Market.KR,
            listOf(ListedStock(Symbol("000660"), "SK하이닉스", Market.KR), ListedStock(Symbol("005930"), "삼성전자", Market.KR)),
            at,
        )
        store.replace(Market.KR, listOf(ListedStock(Symbol("000660"), "SK하이닉스", Market.KR)), at)

        assertEquals(1, store.count(Market.KR))
        assertEquals(1, store.count(Market.US))
        assertEquals(listOf("000660"), store.search("하이닉스", 10).map { it.symbol.value })
        assertEquals(listOf("NVDA"), store.search("nvda", 10).map { it.symbol.value })
        assertEquals(emptyList(), store.search("삼성전자", 10))
    }

    @Test
    fun storesExchangeAndReadsOldRowsAsNull() {
        store.replace(
            Market.KR,
            listOf(
                ListedStock(Symbol("247540"), "에코프로비엠", Market.KR, Exchange.KOSDAQ),
                ListedStock(Symbol("005930"), "삼성전자", Market.KR),
            ),
            at,
        )
        assertEquals(Exchange.KOSDAQ, store.exchangeOf(Symbol("247540"), Market.KR))
        assertEquals(null, store.exchangeOf(Symbol("005930"), Market.KR))
        assertEquals(Exchange.KOSDAQ, store.search("에코프로", 5).single().exchange)
    }
}
