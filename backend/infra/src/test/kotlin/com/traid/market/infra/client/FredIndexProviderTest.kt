package com.traid.market.infra.client

import com.traid.common.SessionStatus
import com.traid.market.command.domain.vo.IndexId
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
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FredIndexProviderTest {
    private lateinit var server: MockWebServer
    private val clock = Clock.fixed(Instant.parse("2026-11-06T12:00:00Z"), ZoneOffset.UTC)

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun provider(key: String = "fred-key") = FredIndexProvider(TraidProperties.Fred(key, server.baseUrl()), clock)

    @Test
    fun skipsDotValues() {
        server.enqueue(jsonResponse(fixture("fred/observations-sp500.json")))
        val q = provider().quote(IndexId.SP500)
        assertEquals(0, BigDecimal("6712.80").compareTo(q.value))
        assertEquals(0, BigDecimal("-42.50").compareTo(q.change))
        assertEquals(0, BigDecimal("-0.0063").compareTo(q.changeRate))
        // 2026-11-05 16:00 뉴욕(EST, UTC-5)
        assertEquals(Instant.parse("2026-11-05T21:00:00Z"), q.asOf)
    }

    @Test
    fun seriesIdsMatchIndexes() {
        repeat(3) { server.enqueue(jsonResponse(fixture("fred/observations-sp500.json"))) }
        val p = provider()
        listOf(IndexId.NASDAQ_COMPOSITE, IndexId.SP500, IndexId.NASDAQ100).forEach { p.quote(it) }
        val series = (1..3).map { server.takeRequest().requestUrl!!.queryParameter("series_id") }
        assertEquals(listOf("NASDAQCOM", "SP500", "NASDAQ100"), series)
    }

    @Test
    fun requestShape() {
        server.enqueue(jsonResponse(fixture("fred/observations-sp500.json")))
        provider().quote(IndexId.SP500)
        val url = server.takeRequest().requestUrl!!
        assertEquals("/fred/series/observations", url.encodedPath)
        assertEquals("fred-key", url.queryParameter("api_key"))
        assertEquals("json", url.queryParameter("file_type"))
        assertEquals("desc", url.queryParameter("sort_order"))
    }

    @Test
    fun statusIsClosed() {
        server.enqueue(jsonResponse(fixture("fred/observations-sp500.json")))
        val q = provider().quote(IndexId.SP500)
        assertEquals(SessionStatus.CLOSED, q.status)
        assertEquals("FRED (일별 종가)", q.source)
        assertTrue(q.configured)
    }

    @Test
    fun unconfiguredWithoutKey() {
        val q = provider("").quote(IndexId.SP500)
        assertFalse(q.configured)
        assertNull(q.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun supportsOnlyUsIndexes() {
        val p = provider()
        assertTrue(p.supports(IndexId.NASDAQ100))
        assertFalse(p.supports(IndexId.KOSPI))
    }

    @Test
    fun benchmarkBarsFlatOhlcWithinRange() {
        server.enqueue(jsonResponse(fixture("fred/observations-nasdaqcom.json")))
        val bars = provider().benchmarkBars(LocalDate.parse("2026-11-04"), LocalDate.parse("2026-11-06"))
        assertEquals(listOf(LocalDate.parse("2026-11-04"), LocalDate.parse("2026-11-05")), bars.map { it.date })
        val b = bars[1]
        assertEquals(0, BigDecimal("22104.30").compareTo(b.open))
        assertEquals(0, b.open.compareTo(b.high))
        assertEquals(0, b.open.compareTo(b.low))
        assertEquals(0, b.open.compareTo(b.close))
        assertEquals(0, BigDecimal.ZERO.compareTo(b.volume))
    }

    @Test
    fun failureDoesNotLeakApiKey() {
        server.enqueue(MockResponse().setResponseCode(500))
        val e = assertFailsWith<IllegalStateException> { provider("super-secret-key").quote(IndexId.SP500) }
        assertFalse(e.message!!.contains("super-secret-key"))
        assertNull(e.cause)
    }
}
