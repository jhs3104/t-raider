package com.traid.market.query

import com.traid.common.Market
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HeatmapServiceTest {
    private val refreshed = Instant.parse("2026-11-10T00:00:00Z")
    private val set =
        ConstituentSetView(
            "sp500",
            "S&P500",
            Market.US,
            "SPY",
            null,
            refreshed,
            listOf(
                ConstituentView(Symbol("XOM"), "Exxon", "에너지", 1.0),
                ConstituentView(Symbol("AAPL"), "Apple", "정보기술", 6.0),
                ConstituentView(Symbol("MSFT"), "Microsoft", "정보기술", 5.0),
            ),
        )
    private val constituents =
        object : IndexConstituentQuery {
            override fun find(index: String) = if (index == "sp500") set else null
        }

    @Test
    fun groupsBySectorBiggestFirstAndKeepsMissingRatesNull() {
        val quotes =
            HeatmapQuoteSource {
                _,
                _,
                ->
                QuoteSnapshot(mapOf(Symbol("AAPL") to 0.012), SessionStatus.CLOSED, Instant.parse("2026-11-10T01:00:00Z"))
            }
        val view = HeatmapService(constituents, quotes).heatmap("sp500")!!

        assertEquals(listOf("정보기술", "에너지"), view.sectors.map { it.name })
        assertEquals(listOf("AAPL", "MSFT"), view.sectors[0].items.map { it.symbol })
        assertEquals(0.012, view.sectors[0].items[0].changeRate)
        assertNull(view.sectors[0].items[1].changeRate)
        assertEquals("CLOSED", view.sessionStatus)
        assertEquals("마감", view.sessionLabel)
        assertEquals(Instant.parse("2026-11-10T01:00:00Z"), view.asOf)
    }

    @Test
    fun fallsBackToConstituentTimeAndRejectsUnknownIndex() {
        val service = HeatmapService(constituents, { _, _ -> QuoteSnapshot(emptyMap(), SessionStatus.OPEN, null) })

        assertEquals(refreshed, service.heatmap("sp500")!!.asOf)
        assertNull(service.heatmap("dow"))
    }
}
