package com.traid.news.infra.client

import com.traid.common.Market
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import com.traid.support.config.TraidProperties
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class YonhapRssFeedTest {
    private fun item(
        n: Int,
        pubDate: String,
        title: String = "기사 $n",
    ) = """
        <item><title><![CDATA[$title]]></title><link>https://www.yna.co.kr/view/AKR$n?input=rss</link>
        <description><![CDATA[앞부분 요약 $n]]></description><pubDate>$pubDate</pubDate><guid>https://www.yna.co.kr/view/AKR$n</guid></item>
    """

    private fun rss(vararg items: String) =
        """<?xml version="1.0" encoding="UTF-8"?><rss version="2.0"><channel><title>t</title>${items.joinToString("")}</channel></rss>"""

    private val economy = rss(item(1, "Mon, 09 Nov 2026 12:00:00 +0900"), item(2, "Mon, 09 Nov 2026 11:00:00 +0900", "금리 인상 &amp; 환율"))
    private val market =
        rss(
            item(2, "Mon, 09 Nov 2026 11:00:00 +0900"),
            item(3, "Mon, 09 Nov 2026 10:00:00 +0900"),
            item(4, "Sun, 08 Nov 2026 10:00:00 +0900"),
        )
    private val from = Instant.parse("2026-11-09T00:00:00Z")
    private val to = Instant.parse("2026-11-09T04:00:00Z")

    private fun feed(
        enabled: Boolean = true,
        urls: List<String> = listOf("e", "m"),
    ) = YonhapRssFeed(TraidProperties.Yonhap(enabled, urls)) { if (it == "e") economy else market }

    @Test
    fun parsesBothFeedsDedupesByLinkAndReadsRfc1123() {
        val result = feed().fetch(from, to, emptyList())
        assertEquals(listOf("기사 1", "금리 인상 & 환율", "기사 3"), result.items.map { it.title })
        val a = result.items[0]
        assertEquals(SourceType.YONHAP_RSS, a.sourceType)
        assertEquals("https://www.yna.co.kr/view/AKR1?input=rss", a.url)
        assertEquals("앞부분 요약 1", a.summary)
        assertEquals("연합뉴스", a.publisher)
        assertEquals(Instant.parse("2026-11-09T03:00:00Z"), a.publishedAt)
        assertTrue(a.symbols.isEmpty())
        assertEquals(Market.KR, a.market)
        assertEquals(Language.KO, a.language)
        assertEquals(TargetPriority.MARKET_KEYWORD, a.targetPriority)
        // 오래된 기사(from 이전)는 빠지고, market 피드는 가장 오래된 항목이 from 이전이라 누락 구간이 없다.
        assertTrue(result.truncated.none { it.query == "m" })
    }

    @Test
    fun reportsTruncationWhenOldestItemIsStillNewerThanFrom() {
        val result = feed().fetch(from, to, emptyList())
        assertEquals(listOf("e"), result.truncated.map { it.query })
    }

    @Test
    fun enabledFlagFollowsConfig() {
        assertTrue(feed().enabled)
        assertFalse(feed(enabled = false).enabled)
    }
}
