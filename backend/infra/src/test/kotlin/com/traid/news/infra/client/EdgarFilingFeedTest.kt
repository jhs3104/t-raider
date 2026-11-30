package com.traid.news.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.Language
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.news.infra.target
import com.traid.support.config.TraidProperties
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EdgarFilingFeedTest {
    private lateinit var server: MockWebServer
    private val now = Instant.parse("2026-11-07T03:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val from = Instant.parse("2026-11-01T00:00:00Z")
    private val nvda = target("NVIDIA", "NVDA", Market.US)

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun feed(userAgent: String = "t-raid test test@example.com"): EdgarFilingFeed {
        val sec = TraidProperties.Sec(userAgent, server.baseUrl(), server.baseUrl())
        val http = EdgarHttp(userAgent)
        return EdgarFilingFeed(sec, EdgarCikDirectory(http, sec, clock), http)
    }

    private fun enqueueNvda() {
        server.enqueue(jsonResponse(fixture("edgar/company_tickers.json")))
        server.enqueue(jsonResponse(fixture("edgar/submissions-nvda.json")))
    }

    @Test
    fun mapsTickerToPaddedCik() {
        enqueueNvda()
        feed().fetch(from, now, listOf(nvda))
        assertEquals("/files/company_tickers.json", server.takeRequest().path)
        assertEquals("/submissions/CIK0001045810.json", server.takeRequest().path)
    }

    @Test
    fun keepsFormsOfInterest() {
        enqueueNvda()
        val result = feed().fetch(from, now, listOf(nvda))
        // 4(Form 4)는 제외, 기간 밖(10-01)의 8-K도 제외
        assertEquals(listOf("edgar:0001045810-26-000100", "edgar:0001045810-26-000098"), result.items.map { it.externalKey.value })
        val first = result.items[0]
        assertEquals("[NVDA] 8-K Current report", first.title)
        assertEquals(ArticleKind.DISCLOSURE, first.kind)
        assertEquals(Language.EN, first.language)
        assertEquals("SEC EDGAR", first.publisher)
        assertEquals(setOf(Symbol("NVDA")), first.symbols)
        assertEquals(Market.US, first.market)
        assertEquals(Instant.parse("2026-11-06T21:15:30Z"), first.publishedAt)
    }

    @Test
    fun aFilingListedLateIsStillPickedUpWithinOneDayBeforeTheCursor() {
        // 접수(2026-11-06T21:15:30Z) 뒤에 커서가 이미 지나갔어도, SEC 목록이 늦게 갱신된 공시를 하루 겹쳐 본다. 중복은 수집 단계가 접수 번호로 거른다.
        enqueueNvda()
        val cursorAfterAcceptance = Instant.parse("2026-11-06T23:00:00Z")
        val result = feed().fetch(cursorAfterAcceptance, now, listOf(nvda))
        assertTrue(result.items.any { it.externalKey.value == "edgar:0001045810-26-000100" })
    }

    @Test
    fun buildsArchiveUrl() {
        enqueueNvda()
        val result = feed().fetch(from, now, listOf(nvda))
        assertEquals(
            "https://www.sec.gov/Archives/edgar/data/1045810/000104581026000100/nvda-20261106.htm",
            result.items[0].url,
        )
    }

    @Test
    fun sendsConfiguredUserAgent() {
        enqueueNvda()
        feed("t-raid hs@example.com").fetch(from, now, listOf(nvda))
        assertEquals("t-raid hs@example.com", server.takeRequest().getHeader("User-Agent"))
        assertEquals("t-raid hs@example.com", server.takeRequest().getHeader("User-Agent"))
    }

    @Test
    fun disabledWithoutUserAgent() {
        val f = feed(userAgent = "")
        assertFalse(f.enabled)
        val result = f.fetch(from, now, listOf(nvda))
        assertTrue(result.items.isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun ignoresNonUsTargetsAndCachesCikDirectory() {
        server.enqueue(jsonResponse(fixture("edgar/company_tickers.json")))
        server.enqueue(jsonResponse(fixture("edgar/submissions-nvda.json")))
        server.enqueue(jsonResponse(fixture("edgar/submissions-nvda.json")))
        val f = feed()
        f.fetch(from, now, listOf(nvda, target("삼성전자", "005930", Market.KR)))
        f.fetch(from, now, listOf(nvda))
        assertEquals(3, server.requestCount) // 티커 표 1회 + 제출 목록 2회
    }
}
