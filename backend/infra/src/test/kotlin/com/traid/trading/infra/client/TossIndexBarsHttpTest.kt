package com.traid.trading.infra.client

import com.traid.common.Market
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.toss.TossClient
import com.traid.testsupport.MutableClock
import com.traid.trading.infra.adapter.RequestPacer
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 공개 생성자로 만든 [TossIndexBars]가 토스에 보내는 요청. MockWebServer만 부른다. */
class TossIndexBarsHttpTest {
    private lateinit var server: MockWebServer
    private val clock = MutableClock(Instant.parse("2026-11-21T00:00:00Z"))
    private val pacer = RequestPacer(Duration.ZERO, { 0L }, {})

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun bars(): TossIndexBars {
        val props = TraidProperties.Toss("my-id", "my-secret", server.baseUrl())
        return TossIndexBars(TossClient(props, HttpClients.restClient(props.baseUrl), clock), pacer, clock)
    }

    private fun enqueuePages() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(jsonResponse(fixture("toss/candles-page1.json")))
        server.enqueue(jsonResponse(fixture("toss/candles-page2.json")))
    }

    private fun candleRequests(): List<String> {
        server.takeRequest()
        return (1 until server.requestCount).map { server.takeRequest().path!! }
    }

    private fun String.hasBefore(stamp: String) =
        contains("before=${stamp.replace("+", "%2B")}") || contains("before=${stamp.replace("+", "%2B").replace(":", "%3A")}")

    @Test
    fun krReadsKospiIndicatorCandlesAndFollowsNextBefore() {
        enqueuePages()
        val got = bars().bars(Market.KR, LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 6))
        assertEquals((3..6).map { LocalDate.of(2026, 11, it) }, got.map { it.date })
        val paths = candleRequests()
        assertEquals(2, paths.size)
        for (p in paths) {
            assertTrue(p.startsWith("/api/v1/market-indicators/KOSPI/candles?"), p)
            assertTrue("interval=1d" in p && "count=200" in p, p)
        }
        assertTrue(paths[0].hasBefore("2026-11-07T00:00:00+09:00"), paths[0])
        assertTrue(paths[1].hasBefore("2026-11-05T00:00:00+09:00"), "the second page follows nextBefore: ${paths[1]}")
    }

    @Test
    fun usReadsSpyStockCandles() {
        enqueuePages()
        val got = bars().bars(Market.US, LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 6))
        assertTrue(got.isNotEmpty())
        val paths = candleRequests()
        assertEquals(2, paths.size)
        for (p in paths) {
            assertTrue(p.startsWith("/api/v1/candles?symbol=SPY&interval=1d"), p)
            assertTrue("count=200" in p, p)
        }
        assertTrue(paths[0].hasBefore("2026-11-07T00:00:00-05:00"), paths[0])
        assertTrue(paths[1].hasBefore("2026-11-05T00:00:00+09:00"), paths[1])
    }

    // 실제 응답(2026-12-04 확인)은 일봉을 그 시장의 자정, UTC로 찍는다: 국내 15:00Z(전날), 미국 05:00Z(겨울)·04:00Z(서머타임).
    // 날짜를 하루 당겨 읽으면 관문이 아직 없는 종가를 쓰게 된다(docs/reference/external-apis.md).
    private fun utcPage(vararg stamps: String): String =
        stamps.joinToString(",", """{"result":{"candles":[""", """],"nextBefore":null}}""") {
            """{"timestamp":"$it","openPrice":"1","highPrice":"1","lowPrice":"1","closePrice":"1","volume":"1"}"""
        }

    @Test
    fun utcStampedBarsAreReadAsTheMarketsOwnDate() {
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(jsonResponse(utcPage("2026-11-05T15:00:00Z", "2026-11-04T15:00:00Z")))
        assertEquals(
            listOf(LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 6)),
            bars().bars(Market.KR, LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 6)).map { it.date },
        )
        server.enqueue(jsonResponse(fixture("toss/token.json")))
        server.enqueue(jsonResponse(utcPage("2026-11-05T05:00:00Z", "2026-11-04T05:00:00Z")))
        assertEquals(
            listOf(LocalDate.of(2026, 11, 4), LocalDate.of(2026, 11, 5)),
            bars().bars(Market.US, LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 6)).map { it.date },
        )
    }
}
