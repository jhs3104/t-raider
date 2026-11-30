package com.traid.market.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.toss.TossClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.assertEquals

class TossPriceHistoryTest {
    private lateinit var server: MockWebServer
    private val clock = Clock.fixed(Instant.parse("2026-11-06T12:00:00Z"), ZoneOffset.UTC)

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
        server.enqueue(jsonResponse(fixture("toss/token.json")))
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun history(): TossPriceHistory {
        val props = TraidProperties.Toss("id", "secret", server.baseUrl())
        return TossPriceHistory(TossClient(props, HttpClients.restClient(props.baseUrl), clock))
    }

    @Test
    fun pagesBackUntilFromIsCovered() {
        server.enqueue(jsonResponse(fixture("toss/candles-page1.json")))
        server.enqueue(jsonResponse(fixture("toss/candles-page2.json")))
        val bars = history().dailyBars(Symbol("005930"), Market.KR, LocalDate.parse("2026-11-04"), LocalDate.parse("2026-11-06"))
        assertEquals(
            listOf("2026-11-04", "2026-11-05", "2026-11-06").map(LocalDate::parse),
            bars.map { it.date },
        )
        assertEquals(0, BigDecimal("105").compareTo(bars[2].close))
        server.takeRequest() // token
        val first = server.takeRequest().requestUrl!!
        val second = server.takeRequest().requestUrl!!
        assertEquals("200", first.queryParameter("count"))
        assertEquals(null, first.queryParameter("before"))
        assertEquals("2026-11-05T00:00:00+09:00", second.queryParameter("before"))
        assertEquals(3, server.requestCount) // from이 덮이면 더 받지 않는다
    }

    @Test
    fun candlesAreReturnedOldestFirst() {
        server.enqueue(jsonResponse(fixture("toss/candles-page1.json")))
        val page = history().candlePage(Symbol("005930"), "1d", 2)
        assertEquals(listOf("2026-11-05", "2026-11-06"), page.candles.map { it.timestamp.toString().take(10) })
        assertEquals("2026-11-05T00:00+09:00", page.nextBefore.toString())
    }

    @Test
    fun beforeIsPassedToTossAndNullCursorEndsPaging() {
        server.enqueue(jsonResponse("""{"result":{"candles":[],"nextBefore":null}}"""))
        val page = history().candlePage(Symbol("005930"), "1d", 50, OffsetDateTime.parse("2026-11-05T00:00:00+09:00"))
        assertEquals(null, page.nextBefore)
        server.takeRequest() // token
        val req = server.takeRequest().requestUrl!!
        assertEquals("2026-11-05T00:00:00+09:00", req.queryParameter("before"))
        assertEquals("50", req.queryParameter("count"))
    }

    @Test
    fun kospiBenchmarkUsesIndicatorCandles() {
        server.enqueue(jsonResponse(fixture("toss/indicator-candles-kospi.json")))
        val bars = history().kospiBars(LocalDate.parse("2026-11-04"), LocalDate.parse("2026-11-05"))
        assertEquals(2, bars.size)
        assertEquals(0, BigDecimal("3960.00").compareTo(bars[1].close))
    }
}
