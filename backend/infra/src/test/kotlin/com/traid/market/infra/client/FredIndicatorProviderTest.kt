package com.traid.market.infra.client

import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.Granularity
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FredIndicatorProviderTest {
    private lateinit var server: MockWebServer
    private val clock = Clock.fixed(Instant.parse("2026-11-07T12:00:00Z"), ZoneOffset.UTC)

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun provider(key: String = "fred-key") = FredIndicatorProvider(TraidProperties.Fred(key, server.baseUrl()), clock)

    @Test
    fun fredSkipsDotsAndKeepsThirty() {
        server.enqueue(jsonResponse(fixture("fred/observations-vix-40.json")))
        val s = provider().snapshot(GlobalIndicatorId.VIX)
        val request = server.takeRequest().requestUrl!!
        assertEquals("VIXCLS", request.queryParameter("series_id"))
        assertEquals("40", request.queryParameter("limit"))
        // 가장 최근(11-06)은 ".", 그 앞(11-05)이 최신 관측이다. 직전 관측은 11-04(18.20).
        assertEquals(0, BigDecimal("18.10").compareTo(s.value))
        assertEquals(0, BigDecimal("-0.10").compareTo(s.change))
        assertEquals(0, BigDecimal("-0.0055").compareTo(s.changeRate))
        assertEquals(30, s.series.size)
        assertEquals(0, BigDecimal("18.10").compareTo(s.series.last().value))
        assertTrue(s.series.zipWithNext().all { (a, b) -> a.time.isBefore(b.time) })
        assertEquals(Granularity.DAILY, s.granularity)
        assertEquals(Instant.parse("2026-11-05T21:00:00Z"), s.asOf) // 16:00 뉴욕(EST)
        assertEquals("FRED (일별)", s.source)
    }

    @Test
    fun fredAndCryptoHaveNoStatus() {
        server.enqueue(jsonResponse(fixture("fred/observations-vix-40.json")))
        assertNull(provider().snapshot(GlobalIndicatorId.VIX).status)
    }

    @Test
    fun ratesHaveNoChangeRate() {
        server.enqueue(jsonResponse(fixture("fred/observations-vix-40.json")))
        val s = provider().snapshot(GlobalIndicatorId.US_10Y)
        assertEquals("DGS10", server.takeRequest().requestUrl!!.queryParameter("series_id"))
        assertNull(s.changeRate)
        assertEquals(0, BigDecimal("-0.10").compareTo(s.change))
    }

    @Test
    fun fredErrorsHideApiKey() {
        server.enqueue(MockResponse().setResponseCode(500))
        val e = assertFailsWith<IllegalStateException> { provider("super-secret-key").snapshot(GlobalIndicatorId.VIX) }
        assertFalse(e.message!!.contains("super-secret-key"))
        assertFalse(e.toString().contains("super-secret-key"))
        assertNull(e.cause)
    }

    @Test
    fun unconfiguredWithoutKeyMakesNoRequest() {
        val s = provider("").snapshot(GlobalIndicatorId.VIX)
        assertFalse(s.configured)
        assertNull(s.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun supportsOnlyFredIds() {
        val p = provider()
        assertTrue(p.supports(GlobalIndicatorId.US_2Y))
        assertFalse(p.supports(GlobalIndicatorId.GOLD))
    }
}
