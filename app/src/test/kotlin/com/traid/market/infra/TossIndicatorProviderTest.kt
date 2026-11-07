package com.traid.market.infra

import com.traid.market.command.domain.GlobalIndicatorId
import com.traid.market.command.domain.Granularity
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.toss.MutableClock
import com.traid.support.toss.TossClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TossIndicatorProviderTest {
    private lateinit var server: MockWebServer
    private val paths = Collections.synchronizedList(mutableListOf<String>())
    private val clock = MutableClock(Instant.parse("2026-11-07T02:00:00Z")) // 토요일 11:00 KST, 금요일 21:00 뉴욕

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
                        p == "/api/v1/prices" -> jsonResponse(etfPrices(url.queryParameter("symbols")!!))
                        p == "/api/v1/candles" ->
                            jsonResponse(
                                candles(url.queryParameter("interval")!!, url.queryParameter("count")!!.toInt(), US_DAILY),
                            )
                        p == "/api/v1/market-indicators/prices" -> jsonResponse(indicatorPrices(url.queryParameter("symbols")!!))
                        p.startsWith("/api/v1/market-indicators/KR_BOND_3Y/candles") ->
                            jsonResponse(candles(url.queryParameter("interval")!!, url.queryParameter("count")!!.toInt(), BOND_DAILY))
                        p.startsWith("/api/v1/market-indicators/") && p.endsWith("/candles") ->
                            jsonResponse(candles(url.queryParameter("interval")!!, url.queryParameter("count")!!.toInt(), KR_DAILY))
                        p == "/api/v1/exchange-rate" ->
                            if (url.queryParameter("dateTime") != null) {
                                jsonResponse(
                                    """{"result":{"rate":"1381.00","midRate":"1380.00","validFrom":"2026-11-06T11:00:00+09:00"}}""",
                                )
                            } else {
                                jsonResponse(fixture("toss/exchange-rate.json"))
                            }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
        server.start()
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun provider(keys: Boolean = true): TossIndicatorProvider {
        val props = TraidProperties.Toss(if (keys) "id" else "", if (keys) "secret" else "", server.baseUrl())
        return TossIndicatorProvider(TossClient(props, HttpClients.restClient(props.baseUrl), clock), clock)
    }

    private fun etfPrices(symbols: String) =
        symbols.split(",").joinToString(",", """{"result":[""", "]}") {
            """{"symbol":"$it","timestamp":"2026-11-06T16:00:00-05:00","lastPrice":"520.00","currency":"USD"}"""
        }

    private fun indicatorPrices(symbols: String) =
        symbols.split(",").joinToString(",", """{"result":[""", "]}") {
            val price =
                when (it) {
                    "KR_BOND_3Y" -> "3.45"
                    "KR_BOND_10Y" -> "3.80"
                    else -> "4000.00"
                }
            """{"symbol":"$it","timestamp":"2026-11-06T15:30:00+09:00","lastPrice":"$price"}"""
        }

    /** 일봉은 고정 목록(최신 먼저), 분봉은 count개를 최신 먼저로 만든다. */
    private fun candles(
        interval: String,
        count: Int,
        daily: List<Pair<String, String>>,
    ): String {
        val rows =
            if (interval == "1d") {
                daily
            } else {
                val end = OffsetDateTime.parse("2026-11-06T15:30:00+09:00")
                (0 until count).map { end.minusMinutes(it.toLong()).toString() to (4000 - it).toString() }
            }
        val body =
            rows.joinToString(",") { (t, c) ->
                """{"timestamp":"$t","openPrice":"$c","highPrice":"$c","lowPrice":"$c","closePrice":"$c","volume":"1"}"""
            }
        return """{"result":{"candles":[$body],"nextBefore":null}}"""
    }

    @Test
    fun etfChangeUsesCloseBeforePriceDate() {
        // 토요일 KST 조회. 가격은 금요일(뉴욕) 것이라 금요일 종가가 아니라 목요일 종가(515)와 비교한다.
        val s = provider().snapshot(GlobalIndicatorId.NASDAQ100)
        assertEquals(0, BigDecimal("520").compareTo(s.value))
        assertEquals(0, BigDecimal("5").compareTo(s.change))
        assertEquals(0, BigDecimal("0.0097").compareTo(s.changeRate))
        assertEquals(OffsetDateTime.parse("2026-11-06T16:00:00-05:00").toInstant(), s.asOf)
        assertEquals(Granularity.INTRADAY, s.granularity)
        assertEquals("토스증권", s.source)
        assertTrue(s.configured)
        assertEquals(120, s.series.size)
        assertTrue(s.series.zipWithNext().all { (a, b) -> a.time.isBefore(b.time) }, "오래된 것부터")
        assertTrue(paths.any { it.startsWith("/api/v1/candles") && it.contains("symbol=QQQ") && it.contains("count=120") })
    }

    @Test
    fun etfPricesFetchedInOneCall() {
        val p = provider()
        listOf(
            GlobalIndicatorId.NASDAQ100,
            GlobalIndicatorId.SEMICONDUCTOR,
            GlobalIndicatorId.DOLLAR,
            GlobalIndicatorId.GOLD,
            GlobalIndicatorId.OIL,
        ).forEach { p.snapshot(it) }
        val priceCalls = paths.filter { it.startsWith("/api/v1/prices") }
        assertEquals(1, priceCalls.size)
        listOf("QQQ", "SOXX", "UUP", "GLD", "USO").forEach { assertTrue(priceCalls.single().contains(it), it) }
    }

    @Test
    fun krBondChangeIsPercentPoint() {
        val s = provider().snapshot(GlobalIndicatorId.KR_BOND_3Y)
        assertEquals(0, BigDecimal("3.45").compareTo(s.value))
        assertEquals(0, BigDecimal("0.05").compareTo(s.change))
        assertNull(s.changeRate)
        assertEquals(Granularity.DAILY, s.granularity)
        assertEquals(0, BigDecimal("3.45").compareTo(s.series.last().value))
        assertTrue(paths.any { it.contains("/KR_BOND_3Y/candles") && it.contains("interval=1d") && it.contains("count=30") })
    }

    @Test
    fun kospiUsesIndicatorPricesAndMinuteSeries() {
        val s = provider().snapshot(GlobalIndicatorId.KOSPI)
        assertEquals(0, BigDecimal("4000").compareTo(s.value))
        assertEquals(0, BigDecimal("40").compareTo(s.change))
        assertEquals(Granularity.INTRADAY, s.granularity)
        assertEquals(120, s.series.size)
    }

    @Test
    fun usdKrwChangeAgainst24HoursAgo() {
        val p = provider()
        val s = p.snapshot(GlobalIndicatorId.USD_KRW)
        assertEquals(0, BigDecimal("1384.90").compareTo(s.value)) // midRate
        assertEquals(0, BigDecimal("4.90").compareTo(s.change))
        assertEquals(0, BigDecimal("0.0036").compareTo(s.changeRate))
        assertEquals(Granularity.INTRADAY, s.granularity)
        assertEquals(7, s.series.size)
        assertEquals(clock.instant().minusSeconds(24 * 3600), s.series.first().time)
        assertEquals(clock.instant(), s.series.last().time)
        val dateTimes =
            paths.filter { it.contains("dateTime=") }.map {
                java.net.URLDecoder
                    .decode(it.substringAfter("dateTime="), "UTF-8")
                    .substringBefore("&")
            }
        assertTrue(dateTimes.any { OffsetDateTime.parse(it).toInstant() == clock.instant().minusSeconds(24 * 3600) })
        // 10분 캐시: 다시 불러도 요청이 늘지 않는다.
        val before = paths.size
        clock.now = clock.now.plusSeconds(300)
        p.snapshot(GlobalIndicatorId.USD_KRW)
        assertEquals(before, paths.size)
    }

    @Test
    fun ewyComesFromTossEtfPrices() {
        val s = provider().snapshot(GlobalIndicatorId.KOREA_ETF)
        assertEquals(0, BigDecimal("520").compareTo(s.value))
        assertTrue(paths.any { it.startsWith("/api/v1/prices") && it.contains("EWY") })
    }

    @Test
    fun unconfiguredWithoutKeysMakesNoRequest() {
        val s = provider(keys = false).snapshot(GlobalIndicatorId.NASDAQ100)
        assertFalse(s.configured)
        assertNull(s.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun supportsTossIds() {
        val p = provider()
        assertTrue(p.supports(GlobalIndicatorId.KOSDAQ))
        assertTrue(p.supports(GlobalIndicatorId.KOREA_ETF))
        assertFalse(p.supports(GlobalIndicatorId.VIX))
        assertFalse(p.supports(GlobalIndicatorId.BITCOIN))
    }

    private companion object {
        val US_DAILY =
            listOf(
                "2026-11-06T00:00:00-05:00" to "520.00",
                "2026-11-05T00:00:00-05:00" to "515.00",
                "2026-11-04T00:00:00-05:00" to "510.00",
            )
        val KR_DAILY =
            listOf(
                "2026-11-06T00:00:00+09:00" to "4000.00",
                "2026-11-05T00:00:00+09:00" to "3960.00",
                "2026-11-04T00:00:00+09:00" to "3900.00",
            )
        val BOND_DAILY =
            listOf(
                "2026-11-06T00:00:00+09:00" to "3.45",
                "2026-11-05T00:00:00+09:00" to "3.40",
                "2026-11-04T00:00:00+09:00" to "3.38",
            )
    }
}
