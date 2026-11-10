package com.traid.market.infra.heatmap

import com.traid.common.Market
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.market.infra.TossSessionStatus
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.toss.TossClient
import com.traid.support.toss.TossRateLimits
import com.traid.testsupport.MutableClock
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TossHeatmapQuoteSourceTest {
    private lateinit var server: MockWebServer
    private val paths = Collections.synchronizedList(mutableListOf<String>())
    private val clock = MutableClock(Instant.parse("2026-11-10T15:00:00Z")) // 화요일 10:00 뉴욕

    /** 이 심볼은 일봉 호출이 실패한다. */
    private val brokenCandles = setOf("BAD")

    @BeforeEach
    fun up() {
        server = MockWebServer()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val p = url.encodedPath
                    paths += request.path!!
                    return when {
                        p.startsWith("/oauth2/token") -> jsonResponse(fixture("toss/token.json"))
                        p == "/api/v1/market-calendar/US" -> MockResponse().setResponseCode(404)
                        p == "/api/v1/prices" -> jsonResponse(prices(url.queryParameter("symbols")!!))
                        p == "/api/v1/candles" ->
                            if (url.queryParameter("symbol") in
                                brokenCandles
                            ) {
                                MockResponse().setResponseCode(500)
                            } else {
                                jsonResponse(candles())
                            }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
        server.start()
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun source(keys: Boolean = true): TossHeatmapQuoteSource {
        val props = TraidProperties.Toss(if (keys) "id" else "", if (keys) "secret" else "", server.baseUrl())
        val toss = TossClient(props, HttpClients.restClient(props.baseUrl), clock, TossRateLimits.unlimited())
        return TossHeatmapQuoteSource(toss, clock, TossSessionStatus(toss, clock), batchSize = 200, timeout = Duration.ofSeconds(20))
    }

    /** 현재가 110, 전일 종가 100 이면 +10%. */
    private fun prices(symbols: String) =
        symbols.split(",").joinToString(",", """{"result":[""", "]}") {
            """{"symbol":"$it","timestamp":"2026-11-10T10:00:00-05:00","lastPrice":"110.00","currency":"USD"}"""
        }

    private fun candles(): String {
        fun c(
            t: String,
            close: String,
        ) = """{"timestamp":"$t","openPrice":"$close","highPrice":"$close","lowPrice":"$close","closePrice":"$close","volume":"1"}"""
        return """{"result":{"candles":[${c(
            "2026-11-10T09:30:00-05:00",
            "108",
        )},${c("2026-11-09T09:30:00-05:00", "100")}],"nextBefore":null}}"""
    }

    private fun symbols(n: Int) = (1..n).map { Symbol("T$it") }

    private fun count(prefix: String) = synchronized(paths) { paths.count { it.startsWith(prefix) } }

    @Test
    fun fetchesPricesInBatchesOfTwoHundredAndComputesChangeFromPreviousClose() {
        val snapshot = source().quotes(Market.US, symbols(450))

        assertEquals(3, count("/api/v1/prices"))
        val sizes =
            synchronized(
                paths,
            ) { paths.filter { it.startsWith("/api/v1/prices") }.map { it.substringAfter("symbols=").split("%2C", ",").size } }
        assertEquals(listOf(50, 200, 200), sizes.sorted())
        assertEquals(450, snapshot.changeRates.size)
        assertEquals(0.1, snapshot.changeRates.getValue(Symbol("T7")), 1e-9)
        assertEquals(SessionStatus.OPEN, snapshot.sessionStatus)
    }

    @Test
    fun cachesForSixtySecondsThenFetchesAgain() {
        val source = source()
        val list = symbols(10)
        source.quotes(Market.US, list)
        val pricesAfterFirst = count("/api/v1/prices")
        val candlesAfterFirst = count("/api/v1/candles")

        clock.now = clock.now.plus(Duration.ofSeconds(30))
        source.quotes(Market.US, list)
        assertEquals(pricesAfterFirst, count("/api/v1/prices"))

        clock.now = clock.now.plus(Duration.ofSeconds(31))
        val snapshot = source.quotes(Market.US, list)
        assertEquals(pricesAfterFirst + 1, count("/api/v1/prices"))
        // 전일 종가는 같은 날이면 다시 받지 않는다.
        assertEquals(candlesAfterFirst, count("/api/v1/candles"))
        assertEquals(10, snapshot.changeRates.size)
    }

    @Test
    fun cachesFailuresForTenMinutesInsteadOfRetryingNonstop() {
        val source = source()
        val both = listOf(Symbol("AAA"), Symbol("BAD"))
        val first = source.quotes(Market.US, both)

        assertEquals(setOf(Symbol("AAA")), first.changeRates.keys)

        fun badCandles() = synchronized(paths) { paths.count { it.startsWith("/api/v1/candles") && it.contains("symbol=BAD") } }
        assertEquals(1, badCandles())

        clock.now = clock.now.plus(Duration.ofSeconds(61))
        source.quotes(Market.US, both)
        assertEquals(1, badCandles()) // 10분 안에는 다시 부르지 않는다

        clock.now = clock.now.plus(Duration.ofMinutes(10))
        source.quotes(Market.US, both)
        assertEquals(2, badCandles())
    }

    @Test
    fun skipsSymbolsAlreadyBeingFetchedByAnotherRequest() {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val p = url.encodedPath
                    paths += request.path!!
                    return when {
                        p.startsWith("/oauth2/token") -> jsonResponse(fixture("toss/token.json"))
                        p == "/api/v1/market-calendar/US" -> MockResponse().setResponseCode(404)
                        p == "/api/v1/prices" ->
                            jsonResponse(
                                prices(url.queryParameter("symbols")!!),
                            ).setBodyDelay(600, java.util.concurrent.TimeUnit.MILLISECONDS)
                        p == "/api/v1/candles" -> jsonResponse(candles())
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
        val source = source()
        val list = symbols(20)
        val first =
            java.util.concurrent.CompletableFuture
                .supplyAsync { source.quotes(Market.US, list) }
        Thread.sleep(200) // 첫 요청이 가격을 기다리는 중
        val second = source.quotes(Market.US, list)

        assertTrue(second.changeRates.isEmpty())
        assertEquals(20, first.get().changeRates.size)
        assertEquals(1, count("/api/v1/prices"))
        assertEquals(20, count("/api/v1/candles"))
    }

    @Test
    fun blankKeysSendNothingAndReturnNoRates() {
        val snapshot = source(keys = false).quotes(Market.US, symbols(5))

        assertTrue(snapshot.changeRates.isEmpty())
        assertNull(snapshot.asOf)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun priceBatchFailureGivesNullChanges() {
        val props = TraidProperties.Toss("id", "secret", server.baseUrl())
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    if (request.requestUrl!!.encodedPath.startsWith("/oauth2/token")) {
                        jsonResponse(fixture("toss/token.json"))
                    } else {
                        MockResponse().setResponseCode(500)
                    }
            }
        val toss = TossClient(props, HttpClients.restClient(props.baseUrl), clock, TossRateLimits.unlimited())
        val snapshot = TossHeatmapQuoteSource(toss, clock, TossSessionStatus(toss, clock)).quotes(Market.US, symbols(3))

        assertTrue(snapshot.changeRates.isEmpty())
    }
}
