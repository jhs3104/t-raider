package com.traid.news.infra.kis

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import com.traid.news.infra.baseUrl
import com.traid.news.infra.client.KisDomesticNewsFeed
import com.traid.news.infra.client.KisOverseasNewsFeed
import com.traid.news.infra.file.NewsRelevance
import com.traid.news.infra.jsonResponse
import com.traid.news.infra.target
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.kis.KisRestClient
import com.traid.testsupport.MutableClock
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KisNewsFeedsTest {
    private lateinit var server: MockWebServer
    private val clock = MutableClock(Instant.parse("2026-11-09T00:00:00Z"))
    private val from = Instant.parse("2026-11-09T00:00:00Z") // 09:00 KST
    private val to = Instant.parse("2026-11-09T03:00:00Z")

    private val keepAll = NewsRelevance(listOf(""), emptyList())

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun kis(key: String = "my-app-key"): KisRestClient {
        val props =
            TraidProperties.Kis(
                key,
                if (key.isEmpty()) "" else "my-app-secret",
                restBaseUrl = server.baseUrl(),
                minRequestInterval = Duration.ZERO,
                rateLimitBackoff = Duration.ZERO,
            )
        return KisRestClient(props, HttpClients.restClient(props.restBaseUrl), clock)
    }

    private fun token() = jsonResponse("""{"access_token":"tok-1","access_token_token_expired":"2026-11-10 09:00:00","expires_in":86400}""")

    private fun page(
        body: String,
        more: Boolean,
    ): MockResponse = jsonResponse(body).setHeader("tr_cont", if (more) "M" else "D")

    private fun kr(
        serial: String,
        time: String,
        title: String,
        vararg iscd: String,
        date: String = "20261109",
        lrdv: String = "01",
    ): String {
        val codes = (1..5).joinToString(",") { "\"iscd$it\":\"${iscd.getOrElse(it - 1) { "" }}\"" }
        val head = """"cntt_usiq_srno":"$serial","news_ofer_entp_code":"2","data_dt":"$date","data_tm":"$time""""
        return """{$head,"hts_pbnt_titl_cntt":"$title","news_lrdv_code":"$lrdv","dorg":"한국경제",$codes}"""
    }

    private fun krBody(vararg rows: String) = """{"rt_cd":"0","output":[${rows.joinToString(",")}]}"""

    @Test
    fun domesticParsesRowsSymbolsAndKstTime() {
        server.enqueue(token())
        server.enqueue(page(krBody(kr("2026110901", "103000", "삼성전자 &quot;호실적&quot;", "005930", " ", "ABC", "00104K")), false))
        val result = KisDomesticNewsFeed(kis(), relevance = keepAll).fetch(from, to, emptyList())

        val a = result.items.single()
        assertEquals(SourceType.KIS_NEWS_KR, a.sourceType)
        assertEquals(ExternalKey("kis-kr:2026110901"), a.externalKey)
        assertEquals("삼성전자 \"호실적\"", a.title)
        assertEquals("", a.summary)
        assertEquals("", a.url)
        assertEquals("한국경제", a.publisher)
        assertEquals(Instant.parse("2026-11-09T01:30:00Z"), a.publishedAt)
        assertEquals(setOf(Symbol("005930"), Symbol("00104K")), a.symbols)
        assertEquals(Market.KR, a.market)
        assertEquals(Language.KO, a.language)
        assertEquals(ArticleKind.NEWS, a.kind)
        assertEquals(TargetPriority.MARKET_KEYWORD, a.targetPriority)
        assertTrue(result.truncated.isEmpty())

        server.takeRequest()
        val req = server.takeRequest()
        assertEquals("FHKST01011800", req.getHeader("tr_id"))
        assertTrue(req.path!!.startsWith("/uapi/domestic-stock/v1/quotations/news-title"))
        assertTrue(req.path!!.contains("FID_INPUT_ISCD="))
    }

    @Test
    fun domesticPagesWithTrContUntilItemsAreOlderThanFrom() {
        server.enqueue(token())
        server.enqueue(page(krBody(kr("3", "120000", "c"), kr("2", "110000", "b")), true))
        server.enqueue(page(krBody(kr("1", "090500", "a"), kr("0", "085900", "old")), true))
        val result = KisDomesticNewsFeed(kis(), relevance = keepAll).fetch(from, to, emptyList())

        assertEquals(listOf("3", "2", "1"), result.items.map { it.externalKey.value.substringAfter(':') })
        assertTrue(result.truncated.isEmpty())
        assertEquals(3, server.requestCount)
        server.takeRequest()
        val first = server.takeRequest()
        assertEquals(null, first.getHeader("tr_cont"))
        val second = server.takeRequest()
        assertEquals("N", second.getHeader("tr_cont"))
        assertTrue(second.path!!.contains("FID_INPUT_DATE_1=20261109"))
        assertTrue(second.path!!.contains("FID_INPUT_HOUR_1=110000"))
    }

    @Test
    fun domesticDropsIrrelevantTitlesButKeepsCodesAndMarketTerms() {
        server.enqueue(token())
        server.enqueue(
            page(
                krBody(
                    kr("1", "100000", "두 달 만난 여자친구…"),
                    kr("2", "100100", "코스피 상승 마감"),
                    kr("3", "100200", "사건 터진 회사", "005930"),
                    kr("4", "100300", "환율 급등 속 열애설"),
                    kr("5", "100400", "오늘의 운세"),
                ),
                false,
            ),
        )
        val result = KisDomesticNewsFeed(kis()).fetch(from, to, emptyList())
        assertEquals(listOf("코스피 상승 마감", "사건 터진 회사"), result.items.map { it.title })
    }

    @Test
    fun domesticLogsLrdvCountsWithoutTitles() {
        val logger = LoggerFactory.getLogger(KisDomesticNewsFeed::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        logger.addAppender(appender)
        try {
            server.enqueue(token())
            server.enqueue(
                page(
                    krBody(
                        kr("1", "100000", "두 달 만난 여자친구…", lrdv = "07"),
                        kr("2", "100100", "코스피 상승 마감", lrdv = "01"),
                        kr("3", "100200", "코스닥 약세", lrdv = "01"),
                    ),
                    false,
                ),
            )
            KisDomesticNewsFeed(kis()).fetch(from, to, emptyList())
        } finally {
            logger.detachAppender(appender)
        }
        val line = appender.list.single().formattedMessage
        assertTrue("fetched=3 kept=2 dropped=1" in line, line)
        assertTrue("01=2" in line && "07=1" in line, line)
        assertFalse("여자친구" in line || "코스피" in line, line)
    }

    @Test
    fun relevanceConfigLoads() {
        val r = NewsRelevance.load()
        assertTrue(r.keep("코스피 마감", false))
        assertFalse(r.keep("두 달 만난 여자친구…", false))
        assertTrue(r.keep("두 달 만난 여자친구…", true))
    }

    @Test
    fun codeNeedsNameInTitleWhenNamesKnown() {
        val names = mapOf("005930" to "삼성전자", "000000" to "(주)뉴 트리")
        val r = NewsRelevance.load()
        val food = "‘흰밥과 계란찜’…수능날 두뇌 ‘풀가동’ 시킬 아침 식단[미담:味談]"
        assertFalse(r.keep(food, listOf("000000"), names))
        assertTrue(r.keep("삼성전자, 3분기 영업익…", listOf("005930"), names))
        assertTrue(r.keep("뉴트리 대표 결혼 소식", listOf("000000"), names))
        assertTrue(r.keep(food, listOf("000000"), emptyMap()))
    }

    @Test
    fun domesticStopsWhenServerHasNoMore() {
        server.enqueue(token())
        server.enqueue(page(krBody(kr("1", "100000", "a")), false))
        val result = KisDomesticNewsFeed(kis(), relevance = keepAll).fetch(from, to, emptyList())
        assertEquals(1, result.items.size)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun domesticReportsTruncationAtPageCap() {
        server.enqueue(token())
        server.enqueue(page(krBody(kr("2", "120000", "b")), true))
        server.enqueue(page(krBody(kr("1", "110000", "a")), true))
        val result = KisDomesticNewsFeed(kis(), maxPages = 2, relevance = keepAll).fetch(from, to, emptyList())
        assertEquals(2, result.items.size)
        val gap = result.truncated.single()
        assertEquals("kis-kr", gap.query)
        assertEquals(Instant.parse("2026-11-09T02:00:00Z"), gap.oldestReached)
        assertEquals("TRUNCATED", gap.reason)
    }

    @Test
    fun domesticPriorityComesFromTargetsOtherwiseMarketWide() {
        server.enqueue(token())
        server.enqueue(
            page(
                krBody(
                    kr("1", "100000", "a", "005930", "000660"),
                    kr("2", "100100", "b", "000660"),
                    kr("3", "100200", "c", "035420"),
                    kr("4", "100300", "d"),
                ),
                false,
            ),
        )
        val targets =
            listOf(
                target("삼성전자", "005930", Market.KR, TargetPriority.WATCHLIST),
                target("SK하이닉스", "000660", Market.KR, TargetPriority.HOLDING),
                target("NAVER", "035420", Market.KR, TargetPriority.INDEX_MEMBER),
            )
        val result = KisDomesticNewsFeed(kis(), relevance = keepAll).fetch(from, to, targets)
        assertEquals(
            listOf(TargetPriority.HOLDING, TargetPriority.HOLDING, TargetPriority.INDEX_MEMBER, TargetPriority.MARKET_KEYWORD),
            result.items.map { it.targetPriority },
        )
    }

    @Test
    fun disabledWithoutKeysAndErrorsCarryNoSecrets() {
        assertFalse(KisDomesticNewsFeed(kis("")).enabled)
        assertFalse(KisOverseasNewsFeed(kis("")).enabled)
        assertTrue(KisDomesticNewsFeed(kis()).enabled)

        server.enqueue(token())
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"msg_cd":"X","msg1":"boom my-app-key my-app-secret"}"""))
        val e = assertFailsWith<IllegalStateException> { KisDomesticNewsFeed(kis(), relevance = keepAll).fetch(from, to, emptyList()) }
        val text = e.message.orEmpty()
        listOf("my-app-key", "my-app-secret").forEach { assertFalse(text.contains(it), it) }
    }

    private fun us(
        key: String,
        time: String,
        title: String,
        symb: String,
    ) =
        """{"news_key":"$key","data_dt":"20261109","data_tm":"$time","class_cd":"01","class_name":"c","source":"Dow Jones","nation_cd":"US","exchange_cd":"NAS","symb":"$symb","symb_name":"n","title":"$title"}"""

    private fun usBody(
        vararg rows: String,
        cts: String = "",
    ) = """{"rt_cd":"0","cts":"$cts","outblock1":[${rows.joinToString(",")}]}"""

    @Test
    fun overseasParsesPagesWithCtsAndMapsSymb() {
        server.enqueue(token())
        server.enqueue(page(usBody(us("k3", "130000", "엔비디아 급등", "NVDA"), us("k2", "120000", "금리 동결", ""), cts = "NEXT1"), true))
        server.enqueue(page(usBody(us("k1", "100000", "애플 신제품", "AAPL"), us("k0", "080000", "old", "MSFT")), true))
        val targets = listOf(target("NVDA", "NVDA", Market.US, TargetPriority.WATCHLIST))
        val result = KisOverseasNewsFeed(kis()).fetch(from, to, targets)

        assertEquals(listOf("kis-us:k3", "kis-us:k2", "kis-us:k1"), result.items.map { it.externalKey.value })
        val first = result.items[0]
        assertEquals(SourceType.KIS_NEWS_US, first.sourceType)
        assertEquals(Instant.parse("2026-11-09T04:00:00Z"), first.publishedAt)
        assertEquals(setOf(Symbol("NVDA")), first.symbols)
        assertEquals("Dow Jones", first.publisher)
        assertEquals(Market.US, first.market)
        assertEquals("", first.url)
        assertEquals(
            listOf(TargetPriority.WATCHLIST, TargetPriority.MARKET_KEYWORD, TargetPriority.MARKET_KEYWORD),
            result.items.map {
                it.targetPriority
            },
        )
        assertTrue(result.items[1].symbols.isEmpty())

        server.takeRequest()
        val firstReq = server.takeRequest()
        assertEquals("HHPSTH60100C1", firstReq.getHeader("tr_id"))
        assertTrue(firstReq.path!!.contains("NATION_CD=US"))
        val second = server.takeRequest()
        assertEquals("N", second.getHeader("tr_cont"))
        assertTrue(second.path!!.contains("CTS=NEXT1"))
        assertTrue(result.truncated.isEmpty())
    }
}
