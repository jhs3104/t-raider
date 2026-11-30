package com.traid.market.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.domain.entity.ListedStock
import com.traid.market.command.domain.repository.ListedStockRepository
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RefreshListedStocksServiceTest {
    private class MemoryRepo : ListedStockRepository {
        val rows = mutableMapOf<Market, List<ListedStock>>()

        override fun replace(
            market: Market,
            stocks: List<ListedStock>,
            refreshedAt: Instant,
        ) {
            rows[market] = stocks
        }

        override fun count(market: Market) = rows[market].orEmpty().size
    }

    private val clock = Clock.fixed(Instant.parse("2026-11-08T22:30:00Z"), ZoneOffset.UTC)

    private fun stocks(
        market: Market,
        n: Int,
    ) = (1..n).map { ListedStock(Symbol(if (market == Market.KR) "%06d".format(it) else "T$it"), "종목$it", market) }

    @Test
    fun replacesEachMarket() {
        val repo = MemoryRepo()
        val report = RefreshListedStocksService({ stocks(it, 3) }, repo, clock, minimumSize = 2).refresh()
        assertEquals(mapOf(Market.KR to 3, Market.US to 3), report.refreshed)
        assertEquals(3, repo.count(Market.KR))
        assertTrue(report.failed.isEmpty())
    }

    @Test
    fun keepsOldListWhenOneMarketFailsOrIsTooSmall() {
        val repo = MemoryRepo().apply { rows[Market.KR] = stocks(Market.KR, 5) }
        val source =
            ListedStockSource { market ->
                if (market == Market.KR) error("download failed") else stocks(market, 1)
            }
        val report = RefreshListedStocksService(source, repo, clock, minimumSize = 2).refresh()
        assertEquals(5, repo.count(Market.KR))
        assertEquals(0, repo.count(Market.US))
        assertTrue(report.failed.getValue(Market.KR).contains("download failed"))
        assertTrue(report.failed.getValue(Market.US).contains("too few"))
    }

    @Test
    fun refreshEmptyFillsOnlyEmptyMarkets() {
        val repo = MemoryRepo().apply { rows[Market.KR] = stocks(Market.KR, 5) }
        val asked = mutableListOf<Market>()
        val source =
            ListedStockSource { market ->
                asked += market
                stocks(market, 3)
            }
        val service = RefreshListedStocksService(source, repo, clock, minimumSize = 2)
        service.refreshEmpty()
        assertEquals(listOf(Market.US), asked)
        assertNull(service.refreshEmpty())
    }
}
