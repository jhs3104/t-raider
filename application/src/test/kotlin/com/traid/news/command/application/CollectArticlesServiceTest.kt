package com.traid.news.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.Article
import com.traid.news.command.domain.ArticleKind
import com.traid.news.command.domain.ArticleRepository
import com.traid.news.command.domain.CollectionCursor
import com.traid.news.command.domain.CollectionGap
import com.traid.news.command.domain.CollectionStateRepository
import com.traid.news.command.domain.CollectionTarget
import com.traid.news.command.domain.ExternalKey
import com.traid.news.command.domain.Language
import com.traid.news.command.domain.SourceType
import com.traid.news.command.domain.TargetPriority
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class CollectArticlesServiceTest {
    private val now = Instant.parse("2026-11-09T01:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private class FakeArticles(
        val rejects: Set<String> = emptySet(),
    ) : ArticleRepository {
        val saved = mutableListOf<Article>()

        override fun existingKeys(keys: Collection<ExternalKey>) = saved.map { it.externalKey }.filterTo(HashSet()) { it in keys }

        override fun save(a: Article) {
            if (a.externalKey.value in rejects) throw IllegalStateException("value too long for column")
            saved += a
        }
    }

    private class FakeState(
        val cursors: MutableMap<SourceType, CollectionCursor> = mutableMapOf(),
        private val startedAt: Instant,
    ) : CollectionStateRepository {
        val gaps = mutableListOf<CollectionGap>()
        var startedCalls = 0

        override fun cursor(s: SourceType) = cursors[s]

        override fun saveCursor(c: CollectionCursor) {
            cursors[c.sourceType] = c
        }

        override fun saveGap(g: CollectionGap) {
            gaps += g
        }

        override fun operationStartedAt(): Instant {
            startedCalls++
            return startedAt
        }
    }

    private class FakeFeed(
        override val sourceType: SourceType = SourceType.NAVER_NEWS,
        override val enabled: Boolean = true,
        val result: FeedResult = FeedResult(emptyList(), emptyList()),
        val failure: RuntimeException? = null,
    ) : ArticleFeed {
        val calls = mutableListOf<Triple<Instant, Instant, List<CollectionTarget>>>()

        override fun fetch(
            from: Instant,
            to: Instant,
            targets: List<CollectionTarget>,
        ): FeedResult {
            calls += Triple(from, to, targets)
            failure?.let { throw it }
            return result
        }
    }

    private fun target(
        query: String,
        priority: TargetPriority,
    ) = CollectionTarget(query, null, Market.KR, priority)

    private fun raw(
        key: String,
        publishedAt: Instant = now.minusSeconds(60),
        priority: TargetPriority = TargetPriority.HOLDING,
    ) = RawArticle(
        sourceType = SourceType.NAVER_NEWS,
        externalKey = ExternalKey(key),
        kind = ArticleKind.NEWS,
        title = "t$key",
        summary = "s",
        url = "https://example.com/$key",
        publisher = null,
        publishedAt = publishedAt,
        symbols = setOf(Symbol("005930")),
        market = Market.KR,
        language = Language.KO,
        targetPriority = priority,
    )

    private fun service(
        feeds: List<ArticleFeed>,
        articles: FakeArticles = FakeArticles(),
        state: FakeState = FakeState(startedAt = now.minusSeconds(3600)),
        targets: List<CollectionTarget> = listOf(target("삼성전자", TargetPriority.HOLDING)),
    ) = CollectArticlesService(feeds, { targets }, articles, state, clock, Duration.ofHours(24))

    @Test
    fun firstRunLooksBack24Hours() {
        val feed = FakeFeed()
        service(listOf(feed)).collect()
        assertEquals(now.minus(Duration.ofHours(24)), feed.calls.single().first)
        assertEquals(now, feed.calls.single().second)
    }

    @Test
    fun existingCursorIsUsedAsFrom() {
        val cursor = Instant.parse("2026-11-09T00:30:00Z")
        val state = FakeState(mutableMapOf(SourceType.NAVER_NEWS to CollectionCursor(SourceType.NAVER_NEWS, cursor)), now)
        val feed = FakeFeed()
        service(listOf(feed), state = state).collect()
        assertEquals(cursor, feed.calls.single().first)
    }

    @Test
    fun duplicateExternalKeyIsSkipped() {
        val articles = FakeArticles()
        val feed = FakeFeed(result = FeedResult(listOf(raw("a"), raw("a")), emptyList()))
        val report = service(listOf(feed), articles).collect()
        assertEquals(1, report.saved)
        assertEquals(1, report.skippedDuplicates)
        assertEquals(1, articles.saved.size)
    }

    @Test
    fun alreadyStoredKeyIsSkipped() {
        val articles = FakeArticles()
        articles.save(
            Article(
                java.util.UUID.randomUUID(),
                SourceType.NAVER_NEWS,
                ExternalKey("a"),
                ArticleKind.NEWS,
                "t",
                "s",
                "u",
                null,
                now,
                now,
                emptySet(),
                null,
                Language.KO,
                false,
                TargetPriority.HOLDING,
            ),
        )
        val feed = FakeFeed(result = FeedResult(listOf(raw("a")), emptyList()))
        val report = service(listOf(feed), articles).collect()
        assertEquals(0, report.saved)
        assertEquals(1, report.skippedDuplicates)
    }

    @Test
    fun sameArticleViaTwoTargetsKeepsHighestPriority() {
        val articles = FakeArticles()
        val feed =
            FakeFeed(
                result =
                    FeedResult(
                        listOf(raw("a", priority = TargetPriority.MARKET_KEYWORD), raw("a", priority = TargetPriority.HOLDING)),
                        emptyList(),
                    ),
            )
        service(listOf(feed), articles).collect()
        assertEquals(TargetPriority.HOLDING, articles.saved.single().targetPriority)
    }

    @Test
    fun collectRecordsGapWhenFeedTruncated() {
        val cursor = Instant.parse("2026-11-09T00:00:00Z")
        val oldest = Instant.parse("2026-11-09T00:40:00Z")
        val state = FakeState(mutableMapOf(SourceType.NAVER_NEWS to CollectionCursor(SourceType.NAVER_NEWS, cursor)), now)
        val feed = FakeFeed(result = FeedResult(emptyList(), listOf(TruncatedQuery("삼성전자", oldest))))
        val report = service(listOf(feed), state = state).collect()
        assertEquals(listOf(CollectionGap(SourceType.NAVER_NEWS, "삼성전자", cursor, oldest, CollectArticlesService.GAP_TRUNCATED)), state.gaps)
        assertEquals(1, report.gaps)
    }

    @Test
    fun rationedGapKeepsItsReasonAndCoversTheWholeWindow() {
        val cursor = Instant.parse("2026-11-09T00:30:00Z")
        val state = FakeState(mutableMapOf(SourceType.NAVER_NEWS to CollectionCursor(SourceType.NAVER_NEWS, cursor)), now)
        val rationed = TruncatedQuery("rationed:120 targets", now, CollectArticlesService.GAP_RATIONED)
        val feed = FakeFeed(result = FeedResult(emptyList(), listOf(rationed)))
        service(listOf(feed), state = state).collect()
        assertEquals(listOf(CollectionGap(SourceType.NAVER_NEWS, "rationed:120 targets", cursor, now, "RATIONED")), state.gaps)
    }

    @Test
    fun disabledFeedIsSkipped() {
        val feed = FakeFeed(sourceType = SourceType.DART, enabled = false)
        val report = service(listOf(feed)).collect()
        assertTrue(feed.calls.isEmpty())
        assertEquals(listOf(SourceType.DART), report.skippedFeeds)
    }

    @Test
    fun articlesPublishedBeforeOperationStartAreBackfill() {
        val articles = FakeArticles()
        val state = FakeState(startedAt = now.minusSeconds(3600))
        val feed =
            FakeFeed(
                result =
                    FeedResult(
                        listOf(raw("old", publishedAt = now.minusSeconds(7200)), raw("new", publishedAt = now.minusSeconds(60))),
                        emptyList(),
                    ),
            )
        service(listOf(feed), articles, state).collect()
        assertTrue(articles.saved.single { it.externalKey.value == "old" }.backfill)
        assertFalse(articles.saved.single { it.externalKey.value == "new" }.backfill)
        assertEquals(1, state.startedCalls)
    }

    @Test
    fun cursorAdvancesToNow() {
        val state = FakeState(startedAt = now)
        service(listOf(FakeFeed()), state = state).collect()
        assertEquals(now, state.cursors.getValue(SourceType.NAVER_NEWS).lastCollectedUntil)
    }

    @Test
    fun failingFeedIsSkippedAndCursorStays() {
        val state = FakeState(startedAt = now)
        val bad = FakeFeed(sourceType = SourceType.NAVER_NEWS, failure = IllegalStateException("boom"))
        val good = FakeFeed(sourceType = SourceType.DART, result = FeedResult(listOf(raw("d")), emptyList()))
        val report = service(listOf(bad, good), state = state).collect()
        assertEquals(null, state.cursors[SourceType.NAVER_NEWS])
        assertEquals(now, state.cursors.getValue(SourceType.DART).lastCollectedUntil)
        assertEquals(1, report.saved)
        assertEquals(listOf(SourceType.NAVER_NEWS), report.skippedFeeds)
    }

    @Test
    fun unsavableArticleIsCountedAndTheRestStillSaved() {
        val articles = FakeArticles(rejects = setOf("bad"))
        val state = FakeState(startedAt = now)
        val feed = FakeFeed(result = FeedResult(listOf(raw("a"), raw("bad"), raw("c")), emptyList()))
        val report = service(listOf(feed), articles, state).collect()
        assertEquals(listOf("a", "c"), articles.saved.map { it.externalKey.value })
        assertEquals(2, report.saved)
        assertEquals(1, report.failed)
        assertEquals(now, state.cursors.getValue(SourceType.NAVER_NEWS).lastCollectedUntil)
    }

    @Test
    fun targetsArePassedInPriorityOrder() {
        val feed = FakeFeed()
        val mixed =
            listOf(
                target("kw", TargetPriority.MARKET_KEYWORD),
                target("h", TargetPriority.HOLDING),
                target("idx", TargetPriority.INDEX_MEMBER),
                target("w", TargetPriority.WATCHLIST),
            )
        service(listOf(feed), targets = mixed).collect()
        assertEquals(
            listOf(TargetPriority.HOLDING, TargetPriority.WATCHLIST, TargetPriority.INDEX_MEMBER, TargetPriority.MARKET_KEYWORD),
            feed.calls
                .single()
                .third
                .map { it.priority },
        )
    }
}
