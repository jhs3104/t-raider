package com.traid.support.toss

import com.traid.common.Symbol
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TossRateGateTest {
    private lateinit var server: MockWebServer
    private val hits = Collections.synchronizedList(mutableListOf<String>())

    @Volatile private var candleStatus = 200

    private val priceBody = """{"result":[{"symbol":"AAPL","timestamp":null,"lastPrice":"1.0","currency":"USD"}]}"""
    private val candleBody = """{"result":{"candles":[],"nextBefore":null}}"""

    @BeforeEach
    fun up() {
        server = MockWebServer()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val p = request.requestUrl!!.encodedPath
                    if (p.startsWith("/oauth2/token")) return jsonResponse(fixture("toss/token.json"))
                    hits += "$p@${System.nanoTime()}"
                    return when {
                        p.endsWith("candles") && candleStatus != 200 -> MockResponse().setResponseCode(candleStatus)
                        p.endsWith("prices") -> jsonResponse(priceBody)
                        else -> jsonResponse(candleBody)
                    }
                }
            }
        server.start()
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun client(limits: TossRateLimits): TossClient {
        val props = TraidProperties.Toss("id", "secret", server.baseUrl())
        return TossClient(props, HttpClients.restClient(props.baseUrl), limits = limits)
    }

    private fun candleHits() = synchronized(hits) { hits.filter { it.contains("candles") } }

    @Test
    fun oneGateSpacesEveryCandlesCallAcrossCallersAndThreads() {
        val interval = Duration.ofMillis(40)
        val gate = TossRateGate("candles", interval)
        val client = client(TossRateLimits(candles = gate, quotes = TossRateGate("prices", Duration.ZERO)))
        val pool = Executors.newFixedThreadPool(4)
        val started = System.nanoTime()
        val jobs =
            (1..10).map { i ->
                pool.submit { if (i % 2 == 0) client.candles(Symbol("AAPL"), "1d", 2) else client.indicatorCandles("KOSPI", "1d", 2) }
            }
        jobs.forEach { it.get(10, TimeUnit.SECONDS) }
        pool.shutdown()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        val times = candleHits().map { it.substringAfter('@').toLong() }.sorted()
        assertEquals(10, times.size)
        assertTrue(elapsedMs >= 9 * 40 - 15, "10 calls must take at least 9 intervals, took $elapsedMs ms")
        assertTrue(times.zipWithNext().all { (a, b) -> (b - a) / 1_000_000 >= 40 - 15 })
    }

    @Test
    fun pricesHaveTheirOwnSlowerGate() {
        val client = client(TossRateLimits(TossRateGate("candles", Duration.ZERO), TossRateGate("prices", Duration.ofMillis(50))))
        val started = System.nanoTime()
        repeat(5) { client.prices(listOf(Symbol("AAPL"))) }
        assertTrue((System.nanoTime() - started) / 1_000_000 >= 4 * 50 - 15)
    }

    @Test
    fun a429PausesAllCandleCallsWithGrowingBackoffAndLogsNoSecrets() {
        val client = client(TossRateLimits.unlimited(backoffBase = Duration.ofMillis(150)))
        candleStatus = 429

        val first = assertFailsWith<IllegalStateException> { client.candles(Symbol("AAPL"), "1d", 2) }
        assertTrue(first.message!!.contains("429"))
        assertTrue(!first.message!!.contains("secret"))
        assertEquals(1, candleHits().size)

        assertFailsWith<TossRateLimitedException> { client.candles(Symbol("MSFT"), "1d", 2) }
        assertFailsWith<TossRateLimitedException> { client.indicatorCandles("KOSPI", "1d", 2) }
        assertEquals(1, candleHits().size)

        client.prices(listOf(Symbol("AAPL")))

        Thread.sleep(200)
        assertFailsWith<IllegalStateException> { client.candles(Symbol("AAPL"), "1d", 2) }
        assertEquals(2, candleHits().size)
        Thread.sleep(200)
        assertFailsWith<TossRateLimitedException> { client.candles(Symbol("AAPL"), "1d", 2) }
        assertEquals(2, candleHits().size)

        Thread.sleep(150)
        candleStatus = 200
        client.candles(Symbol("AAPL"), "1d", 2)
        assertEquals(3, candleHits().size)
        candleStatus = 429
        assertFailsWith<IllegalStateException> { client.candles(Symbol("AAPL"), "1d", 2) }
        Thread.sleep(200)
        candleStatus = 200
        client.candles(Symbol("AAPL"), "1d", 2)
        assertEquals(5, candleHits().size)
    }
}
