package com.traid.news.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.entity.ArticleAlias
import com.traid.news.command.domain.repository.StoredSameArticle
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SameArticleKey
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class SameArticleServiceTest {
    private val t0 = Instant.parse("2026-11-27T01:02:03Z")

    private fun article(
        key: String,
        source: SourceType = SourceType.KIS_NEWS_KR,
        title: String = "삼성전자 3분기 실적",
        publishedAt: Instant = t0,
        market: Market? = Market.KR,
        kind: ArticleKind = ArticleKind.NEWS,
        symbols: Set<String> = emptySet(),
        priority: TargetPriority = TargetPriority.HOLDING,
        url: String = "",
        summary: String = "",
        publisher: String? = null,
    ) = Article(
        id = UUID.randomUUID(),
        sourceType = source,
        externalKey = ExternalKey(key),
        kind = kind,
        title = title,
        summary = summary,
        url = url,
        publisher = publisher,
        publishedAt = publishedAt,
        collectedAt = t0.plusSeconds(600),
        symbols = symbols.map(::Symbol).toSet(),
        market = market,
        language = Language.KO,
        backfill = false,
        targetPriority = priority,
    )

    @Test
    fun titleIsTrimmedAndRunsOfWhitespaceCollapse() {
        assertEquals("삼성전자 3분기 실적", SameArticleService.normalizeTitle("  삼성전자 \t 3분기\n\n실적  "))
        assertEquals(SameArticleService.keyOf(article("a")), SameArticleService.keyOf(article("b", title = " 삼성전자  3분기 실적")))
    }

    @Test
    fun publishedAtIsComparedToTheSecond() {
        assertEquals(SameArticleService.keyOf(article("a")), SameArticleService.keyOf(article("b", publishedAt = t0.plusMillis(400))))
        assertNotEquals(SameArticleService.keyOf(article("a")), SameArticleService.keyOf(article("b", publishedAt = t0.plusSeconds(1))))
    }

    @Test
    fun disclosuresHaveNoKey() {
        assertNull(SameArticleService.keyOf(article("a", kind = ArticleKind.DISCLOSURE)))
    }

    @Test
    fun differentMarketTitleOrTimeIsNotTheSameArticle() {
        val base = SameArticleService.keyOf(article("a"))
        assertNotEquals(base, SameArticleService.keyOf(article("b", market = Market.US)))
        assertNotEquals(base, SameArticleService.keyOf(article("c", market = null)))
        assertNotEquals(base, SameArticleService.keyOf(article("d", title = "삼성전자 3분기 실적 발표")))
    }

    @Test
    fun groupsKeepFirstSeenOrderAndNeverGroupDisclosures() {
        val a = article("a")
        val other = article("o", title = "다른 기사")
        val b = article("b", source = SourceType.YONHAP_RSS)
        val d1 = article("d1", kind = ArticleKind.DISCLOSURE)
        val d2 = article("d2", kind = ArticleKind.DISCLOSURE)
        val groups = SameArticleService.group(listOf(a, other, b, d1, d2))
        assertEquals(listOf(listOf("a", "b"), listOf("o"), listOf("d1"), listOf("d2")), groups.map { g -> g.map { it.externalKey.value } })
    }

    @Test
    fun representativeIsHighestPriorityThenWithSymbolsThenEarlierSource() {
        val keyword = article("kw", priority = TargetPriority.MARKET_KEYWORD, symbols = setOf("005930"))
        val holding = article("h", priority = TargetPriority.HOLDING)
        assertEquals(
            "h",
            SameArticleService
                .merge(listOf(keyword, holding))
                .article.externalKey.value,
        )

        val bare = article("bare")
        val coded = article("coded", symbols = setOf("005930"))
        assertEquals(
            "coded",
            SameArticleService
                .merge(listOf(bare, coded))
                .article.externalKey.value,
        )

        val first = article("first", symbols = setOf("005930"))
        val second = article("second", symbols = setOf("000660"))
        assertEquals(
            "first",
            SameArticleService
                .merge(listOf(first, second))
                .article.externalKey.value,
        )
    }

    @Test
    fun mergedRowTakesRepresentativeFieldsUnionOfSymbolsAndFillsMissingLinkSummaryPublisher() {
        val kis = article("kis-kr:1", symbols = setOf("005930"), title = "삼성전자  3분기 실적")
        val kis2 = article("kis-kr:2", symbols = setOf("000660"))
        val yonhap =
            article(
                "https://yna.example/1",
                source = SourceType.YONHAP_RSS,
                priority = TargetPriority.MARKET_KEYWORD,
                url = "https://yna.example/1",
                summary = "요약",
                publisher = "연합뉴스",
            )
        val merged = SameArticleService.merge(listOf(kis, kis2, yonhap))

        val row = merged.article
        assertEquals(kis.id, row.id)
        assertEquals(kis.externalKey, row.externalKey)
        assertEquals(SourceType.KIS_NEWS_KR, row.sourceType)
        assertEquals(kis.title, row.title)
        assertEquals(TargetPriority.HOLDING, row.targetPriority)
        assertEquals(setOf(Symbol("005930"), Symbol("000660")), row.symbols)
        assertEquals("https://yna.example/1", row.url)
        assertEquals("요약", row.summary)
        assertEquals("연합뉴스", row.publisher)
        assertEquals(
            listOf(
                ArticleAlias(kis2.externalKey, SourceType.KIS_NEWS_KR, "", kis.id, kis2.collectedAt),
                ArticleAlias(yonhap.externalKey, SourceType.YONHAP_RSS, "https://yna.example/1", kis.id, yonhap.collectedAt),
            ),
            merged.aliases,
        )
    }

    @Test
    fun representativeValuesWinOverOtherCopies() {
        val withLink = article("a", url = "https://a.example", summary = "a 요약", publisher = "A")
        val other = article("b", priority = TargetPriority.WATCHLIST, url = "https://b.example", summary = "b 요약", publisher = "B")
        val row = SameArticleService.merge(listOf(other, withLink)).article
        assertEquals("https://a.example", row.url)
        assertEquals("a 요약", row.summary)
        assertEquals("A", row.publisher)
    }

    @Test
    fun singleCopyIsUnchangedAndHasNoAliases() {
        val a = article("a", url = "https://a.example")
        val merged = SameArticleService.merge(listOf(a))
        assertEquals(a, merged.article)
        assertEquals(emptyList<ArticleAlias>(), merged.aliases)
    }

    @Test
    fun storedArticleToAttachToIsTheFirstCollectedThenLowestId() {
        val key = SameArticleService.keyOf(article("a"))!!
        val other = SameArticleService.keyOf(article("o", title = "다른 기사"))!!
        val low = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val high = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val early = UUID.fromString("00000000-0000-0000-0000-000000000009")
        val picked =
            SameArticleService.pickStored(
                listOf(
                    StoredSameArticle(high, key, t0.plusSeconds(10)),
                    StoredSameArticle(low, key, t0.plusSeconds(10)),
                    StoredSameArticle(early, other, t0),
                    StoredSameArticle(low, other, t0.plusSeconds(5)),
                ),
            )
        assertEquals(mapOf(key to low, other to early), picked)
        assertEquals(emptyMap<SameArticleKey, UUID>(), SameArticleService.pickStored(emptyList()))
    }

    @Test
    fun lateCopiesBecomeOneAliasEachAndBringNothingElse() {
        val stored = UUID.randomUUID()
        val y = article("y", source = SourceType.YONHAP_RSS, url = "https://y.example", symbols = setOf("035420"), summary = "요약")
        val k = article("k", symbols = setOf("005930"))
        assertEquals(
            listOf(
                ArticleAlias(y.externalKey, SourceType.YONHAP_RSS, "https://y.example", stored, y.collectedAt),
                ArticleAlias(k.externalKey, SourceType.KIS_NEWS_KR, "", stored, k.collectedAt),
            ),
            SameArticleService.attachLate(stored, listOf(y, k)),
        )
    }
}
