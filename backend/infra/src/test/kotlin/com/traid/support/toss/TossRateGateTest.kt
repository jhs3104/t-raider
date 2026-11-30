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

    /** 일봉 요청에 줄 상태 코드. */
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
        // 종목 일봉과 지표 일봉을 여러 스레드에서 섞어 부른다. 한 문을 같이 지난다.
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
        // 요청이 서버에 닿은 간격도 줄어들지 않는다(여유 15ms).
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

        // 쉬는 중: 어느 일봉 호출이든 요청 없이 바로 실패한다.
        assertFailsWith<TossRateLimitedException> { client.candles(Symbol("MSFT"), "1d", 2) }
        assertFailsWith<TossRateLimitedException> { client.indicatorCandles("KOSPI", "1d", 2) }
        assertEquals(1, candleHits().size)

        // 시세 호출은 같이 쉬지 않는다.
        client.prices(listOf(Symbol("AAPL")))

        // 쉬는 시간(150ms)이 지나면 한 번 더 시도하고, 또 429면 쉬는 시간이 두 배(300ms)가 된다.
        Thread.sleep(200)
        assertFailsWith<IllegalStateException> { client.candles(Symbol("AAPL"), "1d", 2) }
        assertEquals(2, candleHits().size)
        Thread.sleep(200)
        assertFailsWith<TossRateLimitedException> { client.candles(Symbol("AAPL"), "1d", 2) } // 200ms < 300ms
        assertEquals(2, candleHits().size)

        // 풀리면 다시 호출하고, 성공하면 쉬는 시간이 처음으로 돌아간다.
        Thread.sleep(150)
        candleStatus = 200
        client.candles(Symbol("AAPL"), "1d", 2)
        assertEquals(3, candleHits().size)
        candleStatus = 429
        assertFailsWith<IllegalStateException> { client.candles(Symbol("AAPL"), "1d", 2) }
        Thread.sleep(200) // 처음 값(150ms)으로 돌아갔으므로 200ms 뒤에는 풀린다
        candleStatus = 200
        client.candles(Symbol("AAPL"), "1d", 2)
        assertEquals(5, candleHits().size)
    }
}
