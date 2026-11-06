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
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MutableClock(
    var now: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneId.of("UTC")

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now
}

class TossClientTest {
    private lateinit var server: MockWebServer
    private val clock = MutableClock(Instant.parse("2026-11-06T06:00:00Z"))

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun client(props: TraidProperties.Toss = TraidProperties.Toss("my-id", "my-secret", server.baseUrl())) =
        TossClient(props, HttpClients.restClient(props.baseUrl), clock)

    @Test
    fun refusesOrderPaths() {
        val c = client()
        val e1 = assertFailsWith<IllegalStateException> { c.get("/api/v1/orders") }
        assertEquals("토스 주문 API는 1단계에서 호출하지 않는다", e1.message)
        assertFailsWith<IllegalStateException> { c.get("/api/v1/conditional-orders/x") }
        assertFailsWith<IllegalStateException> { c.get("/API/v1/Orders/1") }
        assertFailsWith<IllegalStateException> { c.get("/api/v1/market-indicators/../orders") }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun requestsTokenWithFormBody() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(jsonResponse(fixture("toss/accounts.json")))
        val accounts = client().accounts()
        assertEquals(1, accounts.size)
        assertEquals(2L, accounts[0].accountSeq)
        assertEquals("123-45-678901", accounts[0].accountNo)

        val tokenReq = server.takeRequest()
        assertEquals("POST", tokenReq.method)
        assertEquals("/oauth2/token", tokenReq.path)
        assertTrue(tokenReq.getHeader("Content-Type")!!.startsWith("application/x-www-form-urlencoded"))
        assertEquals("grant_type=client_credentials&client_id=my-id&client_secret=my-secret", tokenReq.body.readUtf8())
        val apiReq = server.takeRequest()
        assertEquals("GET", apiReq.method)
        assertEquals("Bearer tok-1", apiReq.getHeader("Authorization"))
    }

    @Test
    fun reusesTokenUntilNearExpiry() {
        server.enqueue(jsonResponse(fixture("toss/token.json"))) // expires_in 3600
        repeat(2) { server.enqueue(jsonResponse(fixture("toss/accounts.json"))) }
        server.enqueue(jsonResponse("""{"access_token":"tok-2","token_type":"Bearer","expires_in":3600}"""))
        server.enqueue(jsonResponse(fixture("toss/accounts.json")))
        val c = client()

        c.accounts()
        clock.now = clock.now.plusSeconds(3539) // 만료 61초 전
        c.accounts()
        assertEquals(3, server.requestCount) // 토큰 1 + 조회 2
        clock.now = clock.now.plusSeconds(2) // 만료 59초 전
        c.accounts()
        assertEquals(5, server.requestCount) // 토큰 재발급 + 조회
        server.takeRequest()
        server.takeRequest()
        server.takeRequest()
        val third = server.takeRequest()
        assertEquals("/oauth2/token", third.path)
        assertEquals("Bearer tok-2", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun issuesTokenOnlyOnceUnderConcurrency() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        repeat(8) { server.enqueue(jsonResponse(fixture("toss/accounts.json"))) }
        val c = client()
        val threads = (1..8).map { Thread { c.accounts() }.also { t -> t.start() } }
        threads.forEach { it.join() }
        assertEquals(9, server.requestCount)
        val paths = (1..9).map { server.takeRequest().path }
        assertEquals(1, paths.count { it == "/oauth2/token" })
    }

    @Test
    fun parsesDecimalStrings() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(jsonResponse(fixture("toss/prices.json")))
        val prices = client().prices(listOf(Symbol("005930"), Symbol("AAPL")))
        assertEquals(BigDecimal("71200.50"), prices[0].lastPrice)
        assertEquals(OffsetDateTime.parse("2026-11-06T15:19:59+09:00"), prices[0].timestamp)
        assertEquals("KRW", prices[0].currency)
        assertNull(prices[1].timestamp)
        server.takeRequest()
        val req = server.takeRequest()
        assertTrue(req.path!!.startsWith("/api/v1/prices?symbols=005930"), req.path)
        assertEquals("005930,AAPL", req.requestUrl!!.queryParameter("symbols"))
    }

    @Test
    fun parsesCandlesAndEncodesBefore() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(jsonResponse(fixture("toss/candles-page1.json")))
        val before = OffsetDateTime.parse("2026-11-07T00:00:00+09:00")
        val page = client().candles(Symbol("005930"), "1d", 200, before)
        assertEquals(2, page.candles.size)
        assertEquals(BigDecimal("105"), page.candles[0].close)
        assertEquals(BigDecimal("1000"), page.candles[0].volume)
        assertEquals(OffsetDateTime.parse("2026-11-05T00:00:00+09:00"), page.nextBefore)
        server.takeRequest()
        val req = server.takeRequest()
        assertTrue(req.path!!.contains("before=2026-11-07T00:00:00%2B09:00") || req.path!!.contains("%2B09%3A00"), req.path)
        assertEquals("2026-11-07T00:00:00+09:00", req.requestUrl!!.queryParameter("before"))
        assertEquals("200", req.requestUrl!!.queryParameter("count"))
    }

    @Test
    fun sendsAccountHeaderForHoldings() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(jsonResponse(fixture("toss/holdings.json")))
        val holdings = client().holdings(2L)
        assertEquals(BigDecimal("68000.5"), holdings.items[0].averagePurchasePrice)
        assertEquals("삼성전자", holdings.items[0].name)
        server.takeRequest()
        val req = server.takeRequest()
        assertEquals("/api/v1/holdings", req.path)
        assertEquals("2", req.getHeader("X-Tossinvest-Account"))
    }

    @Test
    fun parsesCalendarAndExchangeRate() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(jsonResponse(fixture("toss/calendar-kr-holiday.json")))
        server.enqueue(jsonResponse(fixture("toss/exchange-rate.json")))
        val c = client()
        val cal = c.krCalendar(null)
        assertFalse(cal.today.tradingDay)
        assertTrue(cal.nextBusinessDay.tradingDay)
        assertEquals(BigDecimal("1385.20"), c.exchangeRate().rate)
    }

    @Test
    fun disabledWithoutKeys() {
        val c = client(TraidProperties.Toss("", "", server.baseUrl()))
        assertFalse(c.enabled)
        assertFailsWith<IllegalStateException> { c.accounts() }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun errorsNeverLeakSecretOrToken() {
        server.enqueue(MockResponse401())
        val e = assertFailsWith<IllegalStateException> { client().accounts() }
        assertFalse(e.message!!.contains("my-secret"))
        assertNull(e.cause)

        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(500))
        val e2 = assertFailsWith<IllegalStateException> { client().accounts() }
        assertFalse(e2.message!!.contains("tok-1"))
        assertFalse(e2.message!!.contains("my-secret"))
        assertNull(e2.cause)
    }

    @Suppress("FunctionName")
    private fun MockResponse401() =
        okhttp3.mockwebserver
            .MockResponse()
            .setResponseCode(401)
            .setBody("""{"client_secret":"my-secret"}""")

    /** 토큰은 tok-1, tok-2, ... 순서로 발급한다. accept에 든 토큰만 조회를 통과하고 나머지는 401. */
    private fun authServer(accept: Set<String>): Pair<AtomicInteger, AtomicInteger> {
        val issued = AtomicInteger()
        val apiCalls = AtomicInteger()
        val unauthorized =
            MockResponse()
                .setResponseCode(401)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":"unauthorized"}""")
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path!!.startsWith("/oauth2/token")) {
                        val n = issued.incrementAndGet()
                        return jsonResponse("""{"access_token":"tok-$n","token_type":"Bearer","expires_in":3600}""")
                    }
                    apiCalls.incrementAndGet()
                    val bearer = request.getHeader("Authorization")?.removePrefix("Bearer ")
                    return if (bearer in accept) jsonResponse(fixture("toss/accounts.json")) else unauthorized
                }
            }
        return issued to apiCalls
    }

    @Test
    fun unauthorizedDropsTokenAndRetriesOnceWithFreshToken() {
        val (issued, apiCalls) = authServer(accept = setOf("tok-2"))
        val c = client()
        assertEquals(1, c.accounts().size)
        assertEquals(2, issued.get())
        assertEquals(2, apiCalls.get())
        // 새 토큰은 캐시에 남아 다음 호출에 다시 쓴다.
        c.accounts()
        assertEquals(2, issued.get())
        assertEquals(3, apiCalls.get())
    }

    @Test
    fun secondUnauthorizedFailsWithoutLooping() {
        val (issued, apiCalls) = authServer(accept = emptySet())
        val e = assertFailsWith<IllegalStateException> { client().accounts() }
        assertTrue(e.message!!.contains("status=401"))
        assertTrue(!e.message!!.contains("tok-"))
        assertEquals(2, issued.get())
        assertEquals(2, apiCalls.get())
    }
}
