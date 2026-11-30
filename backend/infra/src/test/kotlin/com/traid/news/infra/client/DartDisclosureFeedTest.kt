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
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DartDisclosureFeedTest {
    private lateinit var server: MockWebServer
    private val from = Instant.parse("2026-11-06T05:00:00Z") // 2026-11-06 14:00 KST
    private val to = Instant.parse("2026-11-07T03:00:00Z")

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun feed() = DartDisclosureFeed(TraidProperties.Dart("dart-key", server.baseUrl()))

    private val targets =
        listOf(
            target("삼성전자", "005930", Market.KR),
            target("SK하이닉스", "000660", Market.KR),
            target("NVIDIA", "NVDA", Market.US),
        )

    @Test
    fun keepsOnlyTargetStockCodes() {
        server.enqueue(jsonResponse(fixture("dart/list-page1.json")))
        server.enqueue(jsonResponse(fixture("dart/list-page2.json")))
        val result = feed().fetch(from, to, targets)
        assertEquals(listOf("dart:20261106000123", "dart:20261107000045"), result.items.map { it.externalKey.value })
        val first = result.items[0]
        assertEquals("[삼성전자] 주요사항보고서(자기주식취득결정)", first.title)
        assertEquals("주요사항보고서(자기주식취득결정)", first.summary)
        assertEquals("https://dart.fss.or.kr/dsaf001/main.do?rcpNo=20261106000123", first.url)
        assertEquals(ArticleKind.DISCLOSURE, first.kind)
        assertEquals(Language.KO, first.language)
        assertEquals("DART", first.publisher)
        assertEquals(setOf(Symbol("005930")), first.symbols)
        assertEquals(Market.KR, first.market)
        // rcept_dt 20261106 -> 한국 시간 자정
        assertEquals(Instant.parse("2026-11-05T15:00:00Z"), first.publishedAt)
    }

    @Test
    fun receivedTodayIsStampedWithTheRunsToTime() {
        server.enqueue(jsonResponse(fixture("dart/list-page1.json")))
        server.enqueue(jsonResponse(fixture("dart/list-page2.json")))
        // to = 2026-11-07 12:00 KST. rcept_dt 20261107(오늘)은 처음 본 시각(to), 20261106(지난날)은 그날 00:00 KST.
        val byKey = feed().fetch(from, to, targets).items.associateBy { it.externalKey.value }
        assertEquals(to, byKey.getValue("dart:20261107000045").publishedAt)
        assertEquals(Instant.parse("2026-11-05T15:00:00Z"), byKey.getValue("dart:20261106000123").publishedAt)
    }

    @Test
    fun receivedBeforeTodayKeepsMidnightKst() {
        server.enqueue(jsonResponse(fixture("dart/list-page1.json")))
        server.enqueue(jsonResponse(fixture("dart/list-page2.json")))
        // to가 다음 날(11-08 09:00 KST)이면 rcept_dt 20261107도 지난날이라 00:00 KST다.
        val nextDay = Instant.parse("2026-11-08T00:00:00Z")
        val byKey = feed().fetch(from, nextDay, targets).items.associateBy { it.externalKey.value }
        assertEquals(Instant.parse("2026-11-06T15:00:00Z"), byKey.getValue("dart:20261107000045").publishedAt)
    }

    @Test
    fun pagesThroughTotalPage() {
        server.enqueue(jsonResponse(fixture("dart/list-page1.json")))
        server.enqueue(jsonResponse(fixture("dart/list-page2.json")))
        feed().fetch(from, to, targets)
        assertEquals(2, server.requestCount)
        val r1 = server.takeRequest().requestUrl!!
        assertEquals("1", r1.queryParameter("page_no"))
        assertEquals("20261106", r1.queryParameter("bgn_de"))
        assertEquals("20261107", r1.queryParameter("end_de"))
        assertEquals("dart-key", r1.queryParameter("crtfc_key"))
        assertEquals("2", server.takeRequest().requestUrl!!.queryParameter("page_no"))
    }

    @Test
    fun status013MeansEmpty() {
        server.enqueue(jsonResponse(fixture("dart/status-013.json")))
        val result = feed().fetch(from, to, targets)
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun nonZeroStatusThrows() {
        server.enqueue(jsonResponse(fixture("dart/status-010.json")))
        assertFailsWith<IllegalStateException> { feed().fetch(from, to, targets) }
    }

    @Test
    fun itemsBeforeStartOfFromDateAreDropped() {
        server.enqueue(jsonResponse(fixture("dart/list-page1.json")))
        server.enqueue(jsonResponse(fixture("dart/list-page2.json")))
        val result = feed().fetch(Instant.parse("2026-11-06T16:00:00Z"), to, targets) // 11-07 01:00 KST
        assertEquals(listOf("dart:20261107000045"), result.items.map { it.externalKey.value })
    }

    @Test
    fun failureMessagesNeverContainTheApiKey() {
        server.shutdown() // 연결 거부
        val ex = assertFailsWith<Exception> { feed().fetch(from, to, targets) }
        var t: Throwable? = ex
        while (t != null) {
            assertTrue(t.message?.contains("dart-key") != true, "leaked in ${t.javaClass}: ${t.message}")
            t = t.cause
        }
    }

    @Test
    fun httpErrorMessageHasNoKey() {
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(500))
        val ex = assertFailsWith<IllegalStateException> { feed().fetch(from, to, targets) }
        assertTrue(ex.message!!.contains("500"))
        assertTrue(!ex.message!!.contains("dart-key"))
    }
}
