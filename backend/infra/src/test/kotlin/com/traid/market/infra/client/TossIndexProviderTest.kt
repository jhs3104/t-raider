package com.traid.market.infra.client

import com.traid.common.SessionStatus
import com.traid.market.command.domain.vo.IndexId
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
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TossIndexProviderTest {
    private lateinit var server: MockWebServer
    private var calendar: String? = "toss/calendar-kr-open.json"
    private var priceBody: String? = null

    @BeforeEach
    fun up() {
        server = MockWebServer()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val p = request.path!!
                    return when {
                        p.startsWith("/oauth2/token") -> jsonResponse(fixture("toss/token.json"))
                        p.startsWith("/api/v1/market-indicators/prices") ->
                            jsonResponse(
                                priceBody ?: fixture("toss/indicator-price-kospi.json"),
                            )
                        p.startsWith(
                            "/api/v1/market-indicators/KOSPI/candles",
                        ) -> jsonResponse(fixture("toss/indicator-candles-kospi.json"))
                        p.startsWith("/api/v1/market-calendar/KR") ->
                            calendar?.let { jsonResponse(fixture(it)) } ?: MockResponse().setResponseCode(500)
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
        server.start()
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun provider(
        now: String,
        keys: Boolean = true,
    ): TossIndexProvider {
        val clock = Clock.fixed(Instant.parse(now), ZoneOffset.UTC)
        val props = TraidProperties.Toss(if (keys) "id" else "", if (keys) "secret" else "", server.baseUrl())
        return TossIndexProvider(TossClient(props, HttpClients.restClient(props.baseUrl), clock), clock)
    }

    @Test
    fun supportsOnlyKospi() {
        val p = provider("2026-11-06T06:30:00Z")
        assertTrue(p.supports(IndexId.KOSPI))
        assertFalse(p.supports(IndexId.SP500))
    }

    @Test
    fun kospiChangeFromPreviousDailyClose() {
        // 금요일 15:30 KST. 최신 일봉(11-06)은 오늘 것이라 11-05 종가 3960을 쓴다.
        val q = provider("2026-11-06T06:30:00Z").quote(IndexId.KOSPI)
        assertEquals(0, BigDecimal("4000").compareTo(q.value))
        assertEquals(0, BigDecimal("40").compareTo(q.change))
        assertEquals(0, BigDecimal("0.0101").compareTo(q.changeRate))
        assertEquals(SessionStatus.CLOSED, q.status)
        assertEquals(Instant.parse("2026-11-06T06:30:00Z"), q.asOf)
        assertTrue(q.configured)
        assertEquals("토스증권", q.source)
    }

    @Test
    fun saturdayComparesFridayCloseWithThursdayClose() {
        // 토요일: 현재가는 금요일 종가(타임스탬프 금 15:30 KST). 기준은 목요일 종가 3960이다.
        val q = provider("2026-11-07T02:00:00Z").quote(IndexId.KOSPI)
        assertEquals(0, BigDecimal("40").compareTo(q.change))
        assertEquals(0, BigDecimal("0.0101").compareTo(q.changeRate))
    }

    @Test
    fun mondayPreOpenComparesFridayCloseWithThursdayClose() {
        val q = provider("2026-11-08T23:00:00Z").quote(IndexId.KOSPI) // 월 08:00 KST
        assertEquals(0, BigDecimal("40").compareTo(q.change))
        assertEquals(SessionStatus.PRE_OPEN, q.status)
    }

    @Test
    fun intradayComparesWithPreviousSessionClose() {
        priceBody = """{"result":[{"symbol":"KOSPI","timestamp":"2026-11-06T10:00:00+09:00","lastPrice":"4010.00"}]}"""
        val q = provider("2026-11-06T01:00:05Z").quote(IndexId.KOSPI)
        assertEquals(0, BigDecimal("50").compareTo(q.change))
        assertEquals(SessionStatus.OPEN, q.status)
    }

    @Test
    fun nullTimestampFallsBackToTodayKst() {
        priceBody = """{"result":[{"symbol":"KOSPI","timestamp":null,"lastPrice":"3990.00"}]}"""
        // 토요일이라 오늘(11-07)보다 앞선 최신 일봉은 11-06 종가 4000
        val q = provider("2026-11-07T02:00:00Z").quote(IndexId.KOSPI)
        assertEquals(0, BigDecimal("-10").compareTo(q.change))
    }

    @Test
    fun holidayWhenCalendarTodayHasNoSession() {
        calendar = "toss/calendar-kr-holiday.json"
        assertEquals(SessionStatus.HOLIDAY, provider("2026-11-06T02:00:00Z").quote(IndexId.KOSPI).status)
    }

    @Test
    fun assumesWeekdaysWhenCalendarFails() {
        calendar = null
        assertEquals(SessionStatus.OPEN, provider("2026-11-06T02:00:00Z").quote(IndexId.KOSPI).status)
        assertEquals(SessionStatus.HOLIDAY, provider("2026-11-07T02:00:00Z").quote(IndexId.KOSPI).status)
    }

    @Test
    fun unconfiguredWithoutKeys() {
        val q = provider("2026-11-06T06:30:00Z", keys = false).quote(IndexId.KOSPI)
        assertFalse(q.configured)
        assertNull(q.value)
        assertNotNull(q.source)
        assertEquals(0, server.requestCount)
    }
}
