package com.traid.news.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.Article
import com.traid.news.command.domain.ArticleKind
import com.traid.news.command.domain.ArticleRepository
import com.traid.news.command.domain.CollectionCursor
import com.traid.news.command.domain.CollectionGap
import com.traid.news.command.domain.CollectionStateRepository
import com.traid.news.command.domain.ExternalKey
import com.traid.news.command.domain.Language
import com.traid.news.command.domain.SourceType
import com.traid.news.command.domain.TargetPriority
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.SourceTypeView
import com.traid.support.DbTest
import com.traid.support.text.takeUtf16Safe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArticleRepositoryJpaTest : DbTest() {
    @Autowired lateinit var repo: ArticleRepository

    @Autowired lateinit var state: CollectionStateRepository

    @Autowired lateinit var query: ArticleQuery

    private val base = Instant.parse("2026-11-07T00:00:00Z")

    private fun article(
        key: String,
        publishedAt: Instant,
        symbols: Set<String> = emptySet(),
        market: Market? = null,
        url: String = "https://x.example/$key",
        title: String = "title $key",
        priority: TargetPriority = TargetPriority.WATCHLIST,
    ) = Article(
        id = UUID.randomUUID(),
        sourceType = SourceType.YONHAP_RSS,
        externalKey = ExternalKey(key),
        kind = ArticleKind.NEWS,
        title = title,
        summary = "summary",
        url = url,
        publisher = "x.example",
        publishedAt = publishedAt,
        collectedAt = base,
        symbols = symbols.map(::Symbol).toSet(),
        market = market,
        language = Language.KO,
        backfill = false,
        targetPriority = priority,
    )

    @Test
    fun savesAndFindsByExternalKey() {
        val key = "https://x.example/${UUID.randomUUID()}"
        assertFalse(repo.existingKeys(listOf(ExternalKey(key))).isNotEmpty())
        repo.save(article(key, base, setOf("005930"), Market.KR))
        assertTrue(repo.existingKeys(listOf(ExternalKey(key))).isNotEmpty())
    }

    @Test
    fun recentCandidatesAreNewestFirst() {
        val tag = UUID.randomUUID().toString()
        val since = Instant.parse("2040-01-01T00:00:00Z")
        repo.save(article("a-$tag", since.plusSeconds(10)))
        repo.save(article("b-$tag", since.plusSeconds(30)))
        repo.save(article("c-$tag", since.plusSeconds(20)))
        repo.save(article("old-$tag", since.minusSeconds(1)))

        val result = query.recentCandidates(since, 2)
        assertEquals(listOf("title b-$tag", "title c-$tag"), result.map { it.title })
        assertEquals(SourceTypeView.YONHAP_RSS, result[0].sourceType)
    }

    @Test
    fun recentFiltersBySymbolMarketAndIds() {
        val tag = UUID.randomUUID().toString()
        val t0 = Instant.parse("2031-01-01T00:00:00Z")
        val kr = article("kr-$tag", t0.plusSeconds(1), setOf("005930", "000660"), Market.KR)
        val us = article("us-$tag", t0.plusSeconds(2), setOf("NVDA"), Market.US)
        repo.save(kr)
        repo.save(us)

        val bySymbol = query.recent(ArticleFilter(symbols = setOf(Symbol("NVDA"))), 0, 50)
        assertEquals(listOf(us.id), bySymbol.filter { it.publishedAt >= t0 }.map { it.id })
        val byMarket = query.recent(ArticleFilter(market = Market.KR), 0, 50).filter { it.publishedAt >= t0 }
        assertEquals(listOf(kr.id), byMarket.map { it.id })
        assertEquals(setOf(Symbol("005930"), Symbol("000660")), byMarket[0].symbols)
        assertEquals(listOf(us.id), query.byIds(listOf(us.id)).map { it.id })
        assertTrue(query.recent(ArticleFilter(ids = emptySet()), 0, 10).isEmpty())
    }

    @Test
    fun recentKeepsOnlyArticlesPublishedAtOrAfterPublishedFrom() {
        val tag = UUID.randomUUID().toString()
        val from = Instant.parse("2032-01-01T00:00:00Z")
        val older = article("older-$tag", from.minusSeconds(1))
        val atFrom = article("at-$tag", from)
        val newer = article("newer-$tag", from.plusSeconds(1))
        listOf(older, atFrom, newer).forEach(repo::save)
        val ids = setOf(older.id, atFrom.id, newer.id)

        assertEquals(listOf(newer.id, atFrom.id), query.recent(ArticleFilter(ids = ids, publishedFrom = from), 0, 20).map { it.id })
        // 쪽 나누기도 하한을 지킨 결과 기준이다.
        assertEquals(listOf(atFrom.id), query.recent(ArticleFilter(ids = ids, publishedFrom = from), 1, 1).map { it.id })
        // 하한이 없으면 지금처럼 전부 나온다.
        assertEquals(3, query.recent(ArticleFilter(ids = ids), 0, 20).size)
    }

    @Test
    fun hidesStoredNaverArticlesAtReadTimeWithoutDeletingThem() {
        val tag = UUID.randomUUID().toString()
        val naver = article("n-$tag", base).copy(sourceType = SourceType.NAVER_NEWS)
        val kis =
            article(
                "k-$tag",
                base,
                symbols = setOf("005930"),
                title = "3분기 실적 발표",
            ).copy(sourceType = SourceType.KIS_NEWS_KR, url = "")
        listOf(naver, kis).forEach(repo::save)

        val shown = query.recent(ArticleFilter(ids = setOf(naver.id, kis.id)), 0, 20).map { it.id }
        assertEquals(listOf(kis.id), shown)
        assertEquals(2, query.byIds(listOf(naver.id, kis.id)).size)
        assertTrue(query.recentCandidates(base.minusSeconds(60), 500).none { it.id == naver.id })
    }

    @Test
    fun hidesStoredIrrelevantKisDomesticRowsAtReadTime() {
        val tag = UUID.randomUUID().toString()

        fun kis(
            n: String,
            title: String,
            symbols: Set<String> = emptySet(),
        ) = article("k$n-$tag", base, symbols = symbols, title = title).copy(sourceType = SourceType.KIS_NEWS_KR, url = "")
        val junk = kis("1", "두 달 만난 여자친구…")
        val market = kis("2", "코스피 상승 마감")
        val withCode = kis("3", "종목 주가 상승", setOf("005930"))
        listOf(junk, market, withCode).forEach(repo::save)

        val ids = setOf(junk.id, market.id, withCode.id)
        assertEquals(setOf(market.id, withCode.id), query.recent(ArticleFilter(ids = ids), 0, 20).map { it.id }.toSet())
        assertEquals(1, query.recent(ArticleFilter(ids = ids), 1, 1).size)
        assertEquals(3, query.byIds(ids).size)
    }

    @Test
    fun cursorGapAndOperationStartRoundTrip() {
        assertNull(state.cursor(SourceType.EDGAR))
        val until = Instant.parse("2026-11-07T01:00:00Z")
        state.saveCursor(CollectionCursor(SourceType.EDGAR, until))
        state.saveCursor(CollectionCursor(SourceType.EDGAR, until.plusSeconds(60)))
        assertEquals(until.plusSeconds(60), state.cursor(SourceType.EDGAR)?.lastCollectedUntil)

        state.saveGap(CollectionGap(SourceType.NAVER_NEWS, "삼성전자", base, until, "TRUNCATED"))
        val first = state.operationStartedAt()
        assertNotNull(first)
        assertEquals(first, state.operationStartedAt())
    }

    @Test
    fun queryExposesCursorsAndRecentGaps() {
        val until = Instant.parse("2026-11-07T01:00:00Z")
        state.saveCursor(CollectionCursor(SourceType.DART, until))
        state.saveGap(CollectionGap(SourceType.DART, "q-gap", base, until, "TRUNCATED"))
        val cursor = query.collectionCursors().single { it.source == SourceTypeView.DART }
        assertEquals(until, cursor.lastCollectedUntil)
        val gap = query.recentGaps(50).first { it.query == "q-gap" }
        assertEquals(SourceTypeView.DART, gap.source)
        assertEquals("TRUNCATED", gap.reason)
        assertEquals(1, query.recentGaps(1).size)
    }

    @Test
    fun savesVeryLongUrlAndKeyIntact() {
        val tag = UUID.randomUUID().toString()
        val url = "https://x.example/" + (0 until 3000).joinToString("") { ((it * 7919) % 26 + 'a'.code).toChar().toString() } + tag
        val a = article(url, Instant.parse("2020-01-01T00:00:00Z")).copy(url = url)
        repo.save(a)
        assertTrue(repo.existingKeys(listOf(ExternalKey(url))).isNotEmpty())
        assertEquals(url, query.byIds(listOf(a.id)).single().url)
    }

    @Test
    fun truncationDoesNotSplitSurrogatePairs() {
        val s = "a" + "\uD83D\uDE00".repeat(3)
        assertEquals("a", s.takeUtf16Safe(2))
        assertEquals("a\uD83D\uDE00", s.takeUtf16Safe(3))
        assertEquals(s, s.takeUtf16Safe(10))
    }
}
