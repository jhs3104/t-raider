package com.traid.news.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.application.CollectArticlesService
import com.traid.news.command.application.TruncatedQuery
import com.traid.news.command.domain.ArticleKind
import com.traid.news.command.domain.Language
import com.traid.news.command.domain.TargetPriority
import com.traid.news.infra.naver.NaverNewsFeed
import com.traid.support.config.TraidProperties
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaverNewsFeedTest {
    private lateinit var server: MockWebServer
    private val now = Instant.parse("2026-11-07T03:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun feed(
        limit: Int = 20000,
        interval: Duration = Duration.ofMinutes(10),
    ) = NaverNewsFeed(TraidProperties.Naver("id", "secret", limit, server.baseUrl()), clock, interval)

    private val samsung = target("삼성전자", "005930", Market.KR)

    private fun pageBody(
        start: Int,
        count: Int,
        baseTime: Instant,
        total: Int,
    ): String {
        val items =
            (0 until count).joinToString(",") { i ->
                val published = baseTime.minusSeconds((start - 1 + i).toLong())
                val rfc = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(published, ZoneOffset.UTC))
                """{"title":"t${start + i}","originallink":"https://x.example/${start + i}","link":"https://n.example/${start + i}","description":"삼성전자 SK하이닉스 NAVER i1 i2 i3 i4","pubDate":"$rfc"}"""
            }
        return """{"total":$total,"start":$start,"display":$count,"items":[$items]}"""
    }

    @Test
    fun naverTitleIsCleaned() {
        server.enqueue(jsonResponse(fixture("naver/news.json")))
        val result = feed().fetch(now.minusSeconds(86400), now, listOf(samsung))
        val first = result.items[0]
        assertEquals("삼성전자, \"HBM4\" 양산 앞당긴다", first.title)
        assertEquals("삼성전자가 <HBM4> 양산을 당긴다 & 투자도 늘린다.", first.summary)
        assertEquals(ArticleKind.NEWS, first.kind)
        assertEquals(Language.KO, first.language)
        assertEquals("www.example-news.co.kr", first.publisher)
    }

    @Test
    fun keyOfferedFromOriginallinkElseLink() {
        server.enqueue(jsonResponse(fixture("naver/news.json")))
        val result = feed().fetch(now.minusSeconds(86400), now, listOf(samsung))
        assertEquals("https://www.example-news.co.kr/article/1", result.items[0].externalKey.value)
        assertEquals("https://n.news.naver.com/mnews/article/002/0000000002", result.items[1].externalKey.value)
        assertEquals("https://n.news.naver.com/mnews/article/002/0000000002", result.items[1].url)
        assertNull(result.items[1].publisher)
    }

    @Test
    fun targetSymbolMarketAndPriorityAreCarried() {
        server.enqueue(jsonResponse(fixture("naver/news.json")))
        server.enqueue(jsonResponse(fixture("naver/news.json")))
        val result =
            feed().fetch(
                now.minusSeconds(86400),
                now,
                listOf(target("증시", null, null, TargetPriority.MARKET_KEYWORD), samsung),
            )
        // 우선순위 순서: HOLDING이 먼저
        assertEquals(setOf(Symbol("005930")), result.items.first().symbols)
        assertEquals(Market.KR, result.items.first().market)
        assertEquals(TargetPriority.HOLDING, result.items.first().targetPriority)
        assertEquals(emptySet(), result.items.last().symbols)
        assertNull(result.items.last().market)
        assertEquals(TargetPriority.MARKET_KEYWORD, result.items.last().targetPriority)
    }

    private fun itemJson(
        title: String,
        original: String = "https://www.example-news.co.kr/a",
        link: String = "https://n.news.naver.com/a",
        description: String = "요약",
    ): String {
        val rfc = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(now.minusSeconds(60), ZoneOffset.UTC))
        return """{"title":"$title","originallink":"$original","link":"$link","description":"$description","pubDate":"$rfc"}"""
    }

    private fun fetchTitles(
        target: com.traid.news.command.domain.CollectionTarget,
        vararg items: String,
    ): List<String> {
        server.enqueue(jsonResponse("""{"total":${items.size},"start":1,"display":${items.size},"items":[${items.joinToString(",")}]}"""))
        return feed().fetch(now.minusSeconds(86400), now, listOf(target)).items.map { it.title }
    }

    @Test
    fun filtersBlockedHostsInLinkAndOriginallink() {
        val kept =
            fetchTitles(
                samsung,
                itemJson("삼성전자 ok"),
                itemJson("삼성전자 sports", original = "https://sports.donga.com/x"),
                itemJson("삼성전자 sub", original = "https://m.sports.chosun.com/x"),
                itemJson("삼성전자 ent", link = "https://m.entertain.naver.com/x"),
                itemJson("삼성전자 kstar", original = "https://www.kstarnews.com/x"),
            )
        assertEquals(listOf("삼성전자 ok"), kept)
    }

    @Test
    fun marketKeywordNeedsKeywordInTitleAndNoEntertainmentTerm() {
        val keyword = target("금리", null, null, TargetPriority.MARKET_KEYWORD)
        val kept =
            fetchTitles(
                keyword,
                itemJson("금리 인하 기대"),
                itemJson("환율 급등", description = "금리 이야기"),
                itemJson("드라마 속 금리 이야기"),
            )
        assertEquals(listOf("금리 인하 기대"), kept)
    }

    @Test
    fun stockTargetKeepsNameInDescriptionAndDropsNameNowhere() {
        val kept =
            fetchTitles(
                samsung,
                itemJson("반도체 업황", description = "삼성전자가 투자"),
                itemJson("삼성전자 실적"),
                itemJson("전혀 다른 기사", description = "관계 없음"),
                itemJson("코드 005930 언급"),
            )
        assertEquals(listOf("반도체 업황", "삼성전자 실적", "코드 005930 언급"), kept)
    }

    @Test
    fun filterConfigLoads() {
        val f = NewsFilters.load()
        assertTrue(f.isBlockedUrl("https://sports.news.naver.com/a"))
        assertTrue(f.isBlockedUrl("https://www.kstarnews.com/a"))
        assertTrue(!f.isBlockedUrl("https://www.hankyung.com/a"))
        assertTrue(f.hasEntertainmentTerm("신작 드라마 방영"))
        assertTrue(!f.hasEntertainmentTerm("금리 동결"))
    }

    @Test
    fun sendsClientHeaders() {
        server.enqueue(jsonResponse(fixture("naver/news.json")))
        feed().fetch(now.minusSeconds(86400), now, listOf(samsung))
        val req = server.takeRequest()
        assertEquals("id", req.getHeader("X-Naver-Client-Id"))
        assertEquals("secret", req.getHeader("X-Naver-Client-Secret"))
        assertEquals("100", req.requestUrl!!.queryParameter("display"))
        assertEquals("date", req.requestUrl!!.queryParameter("sort"))
        assertEquals("삼성전자", req.requestUrl!!.queryParameter("query"))
    }

    @Test
    fun pagesUntilOlderThanFrom() {
        val from = now.minusSeconds(150)
        // 1초 간격 기사. 페이지 1: 0..99초 전, 페이지 2: 100..199초 전 -> 150초 전을 넘으면 멈춘다
        server.enqueue(jsonResponse(pageBody(1, 100, now, 5000)))
        server.enqueue(jsonResponse(pageBody(101, 100, now, 5000)))
        val result = feed().fetch(from, now, listOf(samsung))
        assertEquals(2, server.requestCount)
        assertEquals("1", server.takeRequest().requestUrl!!.queryParameter("start"))
        assertEquals("101", server.takeRequest().requestUrl!!.queryParameter("start"))
        assertEquals(151, result.items.size)
        assertTrue(result.truncated.isEmpty())
    }

    @Test
    fun naverFeedReportsTruncationWhenStartLimitReached() {
        val starts = mutableListOf<Int>()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val start = request.requestUrl!!.queryParameter("start")!!.toInt()
                    starts += start
                    return jsonResponse(pageBody(start, 100, now, 5000))
                }
            }
        val result = feed().fetch(now.minusSeconds(86400 * 30), now, listOf(samsung))
        assertEquals((1..901 step 100).toList(), starts)
        assertEquals(1, result.truncated.size)
        assertEquals("삼성전자", result.truncated[0].query)
        assertEquals(now.minusSeconds(999), result.truncated[0].oldestReached)
        assertEquals(1000, result.items.size)
    }

    @Test
    fun targetsBeyondTheAllowanceBecomeOneRationedGap() {
        server.enqueue(jsonResponse(fixture("naver/news.json")))
        val from = now.minusSeconds(86400)
        // 하루 1번 실행, 한도 1 → 이번 실행 허용량 1회
        val result =
            feed(limit = 1, interval = Duration.ofDays(1)).fetch(
                from,
                now,
                listOf(
                    samsung,
                    target("SK하이닉스", "000660", Market.KR, TargetPriority.WATCHLIST),
                    target("NAVER", "035420", Market.KR, TargetPriority.INDEX_MEMBER),
                ),
            )
        assertEquals(1, server.requestCount)
        assertEquals(listOf(TruncatedQuery("rationed:2 targets", now, CollectArticlesService.GAP_RATIONED)), result.truncated)
    }

    @Test
    fun indexMembersAreVisitedRoundRobinAcrossRuns() {
        val queries = mutableListOf<String>()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    queries += request.requestUrl!!.queryParameter("query")!!
                    return jsonResponse(pageBody(1, 0, now, 0))
                }
            }
        val members = (1..4).map { target("i$it", "00000$it", Market.KR, TargetPriority.INDEX_MEMBER) }
        val targets = listOf(samsung) + members
        // 하루 3번 실행, 한도 9 → 실행마다 3회. 보유 1개 + 구성 종목 2개씩.
        val f = feed(limit = 9, interval = Duration.ofHours(8))
        val runs =
            (1..3).map {
                queries.clear()
                val result = f.fetch(now.minusSeconds(600), now, targets)
                queries.toList() to result.truncated.map { t -> t.query to t.reason }
            }
        assertEquals(listOf("삼성전자", "i1", "i2"), runs[0].first)
        assertEquals(listOf("삼성전자", "i3", "i4"), runs[1].first)
        assertEquals(listOf("삼성전자", "i1", "i2"), runs[2].first)
        runs.forEach { assertEquals(listOf("rationed:2 targets" to CollectArticlesService.GAP_RATIONED), it.second) }
    }

    @Test
    fun noRationedGapWhenEveryTargetFits() {
        server.enqueue(jsonResponse(fixture("naver/news.json")))
        val result = feed().fetch(now.minusSeconds(86400), now, listOf(samsung))
        assertTrue(result.truncated.isEmpty())
    }
}
