package com.traid.account.infra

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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TossHoldingsSourceTest {
    private lateinit var server: MockWebServer
    private val accountCalls = AtomicInteger()
    private val holdingCalls = AtomicInteger()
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
                            jsonResponse(fixture("toss/holdings.json"))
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
        assertFalse(s.enabled)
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
}
