package com.traid.market.infra.client

import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.Granularity
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpbitIndicatorProviderTest {
    private lateinit var server: MockWebServer
    private val paths = Collections.synchronizedList(mutableListOf<String>())
    private val clock = Clock.fixed(Instant.parse("2026-11-07T02:00:00Z"), ZoneOffset.UTC)

    @BeforeEach
    fun up() {
        server = MockWebServer()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    paths += request.path!!
                    return when {
                        request.requestUrl!!.encodedPath == "/v1/ticker" -> jsonResponse(fixture("upbit/ticker.json"))
                        request.requestUrl!!.encodedPath.startsWith(
                            "/v1/candles/minutes/10",
                        ) -> jsonResponse(fixture("upbit/candles-10m.json"))
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
        server.start()
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun provider(enabled: Boolean = true) = UpbitIndicatorProvider(TraidProperties.Upbit(server.baseUrl(), enabled), clock)

    @Test
    fun upbitParsesNumbersAndSeries() {
        val p = provider()
        assertNull(p.snapshot(GlobalIndicatorId.ETHEREUM).status)
        val btc = p.snapshot(GlobalIndicatorId.BITCOIN)
        assertEquals(0, BigDecimal("133450000").compareTo(btc.value))
        assertEquals(0, BigDecimal("-1550000").compareTo(btc.change))
        assertEquals(0, BigDecimal("-0.0114814815").compareTo(btc.changeRate))
        assertEquals(Granularity.INTRADAY, btc.granularity)
        assertEquals("업비트", btc.source)
        assertTrue(btc.configured)
        assertEquals(3, btc.series.size)
        assertEquals(Instant.parse("2026-11-07T00:50:00Z"), btc.series.first().time) // 오래된 것부터, UTC
        assertEquals(0, BigDecimal("133450000").compareTo(btc.series.last().value))
        assertEquals(Instant.ofEpochMilli(1794103200000), btc.asOf)

        val eth = p.snapshot(GlobalIndicatorId.ETHEREUM)
        assertEquals(0, BigDecimal("4850000").compareTo(eth.value))
        assertEquals(0, BigDecimal("50000").compareTo(eth.change))
        assertEquals(0, BigDecimal("0.0104166667").compareTo(eth.changeRate))

        // 현재가는 한 번에 묶어서 받는다.
        val tickers = paths.filter { it.startsWith("/v1/ticker") }
        assertEquals(1, tickers.size)
        assertTrue(tickers.single().contains("KRW-BTC") && tickers.single().contains("KRW-ETH"))
        assertTrue(paths.any { it.startsWith("/v1/candles/minutes/10") && it.contains("market=KRW-BTC") && it.contains("count=144") })
    }

    @Test
    fun upbitDisabledMakesNoRequest() {
        val s = provider(enabled = false).snapshot(GlobalIndicatorId.BITCOIN)
        assertFalse(s.configured)
        assertNull(s.value)
        assertEquals("출처 미설정", s.source)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun supportsOnlyCoins() {
        val p = provider()
        assertTrue(p.supports(GlobalIndicatorId.ETHEREUM))
        assertFalse(p.supports(GlobalIndicatorId.GOLD))
    }
}
