package com.traid.market.infra.client

import com.traid.common.Symbol
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.toss.TossClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals

class TossStockNameLookupTest {
    private lateinit var server: MockWebServer
    private val clock = Clock.fixed(Instant.parse("2026-11-06T12:00:00Z"), ZoneOffset.UTC)

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun lookup(
        id: String = "id",
        secret: String = "secret",
    ): TossStockNameLookup {
        val props = TraidProperties.Toss(id, secret, server.baseUrl())
        return TossStockNameLookup(TossClient(props, HttpClients.restClient(props.baseUrl), clock), clock)
    }

    @Test
    fun unknownTickerGetsItsNameFromTossAndIsCached() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(
            jsonResponse("""{"result":[{"symbol":"KO","name":"코카콜라","englishName":"Coca-Cola","market":"NYSE","currency":"USD"}]}"""),
        )
        val names = lookup()
        val ko = Symbol("KO")
        val zzzz = Symbol("ZZZZ")
        assertEquals(mapOf(ko to "코카콜라"), names.lookup(listOf(ko, zzzz)))
        server.takeRequest() // token
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/v1/stocks", req.requestUrl!!.encodedPath)
        assertEquals("KO,ZZZZ", req.requestUrl!!.queryParameter("symbols"))
        // 두 번째 조회는 캐시(못 찾은 종목 포함)에서 나오고 요청을 더 보내지 않는다.
        assertEquals(mapOf(ko to "코카콜라"), names.lookup(listOf(ko, zzzz)))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun unconfiguredTossSendsNothingAndGivesNoNames() {
        val names = lookup(id = "", secret = "")
        assertEquals(emptyMap(), names.lookup(listOf(Symbol("KO"))))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun tossFailureGivesNoNamesAndBacksOff() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(MockResponse().setResponseCode(500))
        val names = lookup()
        assertEquals(emptyMap(), names.lookup(listOf(Symbol("KO"))))
        val after = server.requestCount
        assertEquals(emptyMap(), names.lookup(listOf(Symbol("KO"))))
        assertEquals(after, server.requestCount)
    }
}
