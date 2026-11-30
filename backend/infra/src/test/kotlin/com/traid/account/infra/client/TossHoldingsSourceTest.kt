package com.traid.account.infra.client

import com.traid.common.Market
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.toss.TossClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TossHoldingsSourceTest {
    private lateinit var server: MockWebServer
    private val accountCalls = AtomicInteger()
    private val holdingCalls = AtomicInteger()
    private var holdingsBody: String? = null
    private var now = Instant.parse("2026-11-07T00:00:00Z")
    private val clock =
        object : Clock() {
            override fun getZone(): ZoneId = ZoneId.of("UTC")

            override fun withZone(zone: ZoneId) = this

            override fun instant() = now
        }

    @BeforeEach
    fun up() {
        server = MockWebServer()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val p = request.path!!
                    return when {
                        p.startsWith("/oauth2/token") -> jsonResponse(fixture("toss/token.json"))
                        p.startsWith("/api/v1/accounts") -> {
                            accountCalls.incrementAndGet()
                            jsonResponse(
                                """{"result":[{"accountNo":"1","accountSeq":1,"accountType":"PENSION"},""" +
                                    """{"accountNo":"2","accountSeq":2,"accountType":"BROKERAGE"}]}""",
                            )
                        }
                        p.startsWith("/api/v1/holdings") -> {
                            holdingCalls.incrementAndGet()
                            jsonResponse(holdingsBody ?: fixture("toss/holdings.json"))
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
        server.start()
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun source(keys: Boolean = true): TossHoldingsSource {
        val props = TraidProperties.Toss(if (keys) "id" else "", if (keys) "secret" else "", server.baseUrl())
        return TossHoldingsSource(TossClient(props, HttpClients.restClient(props.baseUrl), clock), clock)
    }

    @Test
    fun holdingsEmptyWhenTossDisabled() {
        val s = source(keys = false)
        assertTrue(s.holdings().isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun mapsHoldingsAndCachesForFiveMinutes() {
        val s = source()
        val first = s.holdings()
        assertEquals(1, first.size)
        assertEquals("005930", first[0].symbol.value)
        assertEquals(Market.KR, first[0].market)
        // (71200-68000.5)/68000.5 = 0.04705...
        assertEquals(0, first[0].profitRate.setScale(4, java.math.RoundingMode.HALF_UP).compareTo("0.0471".toBigDecimal()))
        assertTrue(first[0].profitRate.signum() > 0)
        s.holdings()
        now = now.plusSeconds(299)
        s.holdings()
        assertEquals(1, holdingCalls.get())
        now = now.plusSeconds(2)
        s.holdings()
        assertEquals(2, holdingCalls.get())
        assertEquals(1, accountCalls.get())
        val seqs = generateSequence { server.takeRequest(10, java.util.concurrent.TimeUnit.MILLISECONDS) }.toList()
        assertTrue(seqs.filter { it.path!!.startsWith("/api/v1/holdings") }.all { it.getHeader("X-Tossinvest-Account") == "2" })
    }

    @Test
    fun failureBacksOffThirtySecondsAndKeepsPreviousResult() {
        val s = source()
        val good = s.holdings()
        now = now.plusSeconds(301)
        holdingsBody = "not json"
        assertEquals(good, s.holdings())
        assertEquals(2, holdingCalls.get())
        now = now.plusSeconds(29)
        assertEquals(good, s.holdings())
        assertEquals(2, holdingCalls.get())
        now = now.plusSeconds(2)
        s.holdings()
        assertEquals(3, holdingCalls.get())
    }

    @Test
    fun marketCountryIsMatchedCaseInsensitivelyWithAliases() {
        assertEquals(Market.KR, TossHoldingsSource.marketOf("kr", null, "AAPL"))
        assertEquals(Market.KR, TossHoldingsSource.marketOf("KOR", null, "AAPL"))
        assertEquals(Market.KR, TossHoldingsSource.marketOf(" Korea ", null, "AAPL"))
        assertEquals(Market.US, TossHoldingsSource.marketOf("us", null, "005930"))
        assertEquals(Market.US, TossHoldingsSource.marketOf("USA", null, "005930"))
    }

    @Test
    fun unknownCountryFallsBackToCurrency() {
        assertEquals(Market.KR, TossHoldingsSource.marketOf(null, "krw", "AAPL"))
        assertEquals(Market.US, TossHoldingsSource.marketOf("NASDAQ", "USD", "005930"))
    }

    @Test
    fun noCountryOrCurrencyFallsBackToSymbolShape() {
        assertEquals(Market.KR, TossHoldingsSource.marketOf(null, null, "005930"))
        assertEquals(Market.KR, TossHoldingsSource.marketOf("??", "", "0126Z0"))
        assertEquals(Market.US, TossHoldingsSource.marketOf(null, null, "AAPL"))
        assertEquals(Market.US, TossHoldingsSource.marketOf(null, "JPY", "BRK.B"))
        assertEquals(Market.US, TossHoldingsSource.marketOf(null, null, "GOOGLE"))
    }

    @Test
    fun holdingsWithUnusualMarketCountryAreKept() {
        val samsung = """{"symbol":"005930","name":"삼성전자","marketCountry":"KOR","currency":"KRW","quantity":"10","lastPrice":"71200"}"""
        val nvidia = """{"symbol":"NVDA","name":"NVIDIA","currency":"USD","quantity":"2","lastPrice":"140"}"""
        holdingsBody = """{"result":{"items":[$samsung,$nvidia]}}"""
        val held = source().holdings().associate { it.symbol.value to it.market }
        assertEquals(mapOf("005930" to Market.KR, "NVDA" to Market.US), held)
    }
}
