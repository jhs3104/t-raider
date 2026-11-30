package com.traid.news.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.entity.ArticleAlias
import com.traid.news.command.domain.entity.CollectionCursor
import com.traid.news.command.domain.entity.CollectionGap
import com.traid.news.command.domain.repository.ArticleRepository
import com.traid.news.command.domain.repository.CollectionStateRepository
import com.traid.news.command.domain.repository.StoredSameArticle
import com.traid.news.command.domain.service.SameArticleService
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SameArticleKey
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class CollectArticlesUseCaseTest {
    private val now = Instant.parse("2026-11-09T01:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private class FakeArticles(
        /** 저장이 실패하는 기사 키. 실패하면 기사도 그 다른 출처도 남지 않는다(한 트랜잭션). */
        val rejects: Set<String> = emptySet(),
        /** existingKeys에는 안 보였지만 저장할 때는 이미 있는 다른 출처 키(그 사이 다른 곳에서 들어온 경우). */
        val takenMeanwhile: Set<String> = emptySet(),
        val failAttach: Boolean = false,
    ) : ArticleRepository {
        val saved = mutableListOf<Article>()
        val aliases = mutableListOf<ArticleAlias>()

        override fun existingKeys(keys: Collection<ExternalKey>) =
            (saved.map { it.externalKey } + aliases.map { it.externalKey }).filterTo(HashSet()) { it in keys }

        override fun save(
            a: Article,
            aliases: List<ArticleAlias>,
        ): Int {
            if (a.externalKey.value in rejects) throw IllegalStateException("value too long for column")
            saved += a
            return insert(aliases)
        }

        override fun attachAliases(
            articleId: UUID,
            aliases: List<ArticleAlias>,
        ): Int {
            if (failAttach) throw IllegalStateException("connection lost")
            check(saved.any { it.id == articleId })
            return insert(aliases)
        }

        private fun insert(list: List<ArticleAlias>): Int {
            val fresh = list.filter { it.externalKey.value !in takenMeanwhile && it.externalKey !in existingKeys(listOf(it.externalKey)) }
            aliases += fresh
            return fresh.size
        }

        override fun findSameArticleCandidates(keys: Collection<SameArticleKey>): List<StoredSameArticle> =
            saved.mapNotNull { a -> SameArticleService.keyOf(a)?.takeIf { it in keys }?.let { StoredSameArticle(a.id, it, a.collectedAt) } }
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
    ) = CollectArticlesUseCase(feeds, { targets }, articles, state, clock, Duration.ofHours(24))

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
        assertEquals(listOf(CollectionGap(SourceType.NAVER_NEWS, "삼성전자", cursor, oldest, CollectArticlesUseCase.GAP_TRUNCATED)), state.gaps)
        assertEquals(1, report.gaps)
    }

    @Test
    fun rationedGapKeepsItsReasonAndCoversTheWholeWindow() {
        val cursor = Instant.parse("2026-11-09T00:30:00Z")
        val state = FakeState(mutableMapOf(SourceType.NAVER_NEWS to CollectionCursor(SourceType.NAVER_NEWS, cursor)), now)
        val rationed = TruncatedQuery("rationed:120 targets", now, CollectArticlesUseCase.GAP_RATIONED)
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

    private fun copy(
        key: String,
        source: SourceType,
        title: String = "삼성전자 3분기 실적",
        publishedAt: Instant = now.minusSeconds(60),
        market: Market? = Market.KR,
        kind: ArticleKind = ArticleKind.NEWS,
        symbols: Set<String> = emptySet(),
        priority: TargetPriority = TargetPriority.HOLDING,
        url: String = "",
        summary: String = "",
        publisher: String? = null,
    ) = RawArticle(
        sourceType = source,
        externalKey = ExternalKey(key),
        kind = kind,
        title = title,
        summary = summary,
        url = url,
        publisher = publisher,
        publishedAt = publishedAt,
        symbols = symbols.map(::Symbol).toSet(),
        market = market,
        language = Language.KO,
        targetPriority = priority,
    )

    private fun feedOf(
        source: SourceType,
        vararg items: RawArticle,
    ) = FakeFeed(sourceType = source, result = FeedResult(items.toList(), emptyList()))

    private val kis1 = copy("kis-kr:1", SourceType.KIS_NEWS_KR, symbols = setOf("005930"))
    private val kis2 = copy("kis-kr:2", SourceType.KIS_NEWS_KR, title = " 삼성전자  3분기 실적", symbols = setOf("000660"))
    private val yonhap =
        copy(
            "https://yna.example/1",
            SourceType.YONHAP_RSS,
            priority = TargetPriority.MARKET_KEYWORD,
            url = "https://yna.example/1",
            summary = "연합 요약",
            publisher = "연합뉴스",
        )

    @Test
    fun sameArticleFromThreeCopiesInOneRunIsStoredAsOneRow() {
        val articles = FakeArticles()
        val state = FakeState(startedAt = now.minusSeconds(3600))
        val feeds = listOf(feedOf(SourceType.KIS_NEWS_KR, kis1, kis2), feedOf(SourceType.YONHAP_RSS, yonhap))
        val report = service(feeds, articles, state).collect()

        val row = articles.saved.single()
        assertEquals(ExternalKey("kis-kr:1"), row.externalKey)
        assertEquals(SourceType.KIS_NEWS_KR, row.sourceType)
        assertEquals("삼성전자 3분기 실적", row.title)
        assertEquals(TargetPriority.HOLDING, row.targetPriority)
        assertEquals(setOf(Symbol("005930"), Symbol("000660")), row.symbols)
        assertEquals("https://yna.example/1", row.url)
        assertEquals("연합 요약", row.summary)
        assertEquals("연합뉴스", row.publisher)
        assertEquals(
            listOf(
                ArticleAlias(ExternalKey("kis-kr:2"), SourceType.KIS_NEWS_KR, "", row.id, now),
                ArticleAlias(ExternalKey("https://yna.example/1"), SourceType.YONHAP_RSS, "https://yna.example/1", row.id, now),
            ),
            articles.aliases,
        )
        assertEquals(1, report.saved)
        assertEquals(2, report.merged)
        assertEquals(0, report.skippedDuplicates)
        assertEquals(now, state.cursors.getValue(SourceType.KIS_NEWS_KR).lastCollectedUntil)
        assertEquals(now, state.cursors.getValue(SourceType.YONHAP_RSS).lastCollectedUntil)
    }

    @Test
    fun representativeIsTheEarlierSourceWhenPriorityAndSymbolsTie() {
        val articles = FakeArticles()
        val yonhapHolding = yonhap.copy(targetPriority = TargetPriority.HOLDING, symbols = setOf(Symbol("005930")))
        service(listOf(feedOf(SourceType.YONHAP_RSS, yonhapHolding), feedOf(SourceType.KIS_NEWS_KR, kis1)), articles).collect()
        assertEquals(SourceType.YONHAP_RSS, articles.saved.single().sourceType)
        assertEquals(listOf(ExternalKey("kis-kr:1")), articles.aliases.map { it.externalKey })
    }

    @Test
    fun otherSourceKeysAreDuplicatesInTheNextRun() {
        val articles = FakeArticles()
        val feeds = listOf(feedOf(SourceType.KIS_NEWS_KR, kis1, kis2), feedOf(SourceType.YONHAP_RSS, yonhap))
        service(feeds, articles).collect()
        val second = service(feeds, articles).collect()
        assertEquals(0, second.saved)
        assertEquals(0, second.merged)
        assertEquals(3, second.skippedDuplicates)
        assertEquals(1, articles.saved.size)
        assertEquals(2, articles.aliases.size)
    }

    @Test
    fun lateCopyFromAnotherRunIsRememberedWithoutChangingTheStoredRow() {
        val articles = FakeArticles()
        service(listOf(feedOf(SourceType.KIS_NEWS_KR, kis1)), articles).collect()
        val stored = articles.saved.single()

        val lateWithCode = yonhap.copy(symbols = setOf(Symbol("035420")))
        val report = service(listOf(feedOf(SourceType.YONHAP_RSS, lateWithCode)), articles).collect()

        assertEquals(listOf(stored), articles.saved)
        assertEquals("", articles.saved.single().url)
        assertEquals(setOf(Symbol("005930")), articles.saved.single().symbols)
        assertEquals(
            listOf(ArticleAlias(ExternalKey("https://yna.example/1"), SourceType.YONHAP_RSS, "https://yna.example/1", stored.id, now)),
            articles.aliases,
        )
        assertEquals(0, report.saved)
        assertEquals(1, report.merged)
    }

    @Test
    fun differentTitleTimeMarketOrKindIsNotMerged() {
        val articles = FakeArticles()
        val base = copy("k:base", SourceType.KIS_NEWS_KR)
        val items =
            listOf(
                copy("y:title", SourceType.YONHAP_RSS, title = "삼성전자 3분기 실적 발표"),
                copy("y:time", SourceType.YONHAP_RSS, publishedAt = now.minusSeconds(59)),
                copy("y:market", SourceType.YONHAP_RSS, market = Market.US),
            )
        val d1 = copy("dart:1", SourceType.DART, kind = ArticleKind.DISCLOSURE, title = "주요사항보고서")
        val d2 = copy("dart:2", SourceType.DART, kind = ArticleKind.DISCLOSURE, title = "주요사항보고서")
        val report =
            service(
                listOf(
                    feedOf(SourceType.KIS_NEWS_KR, base),
                    feedOf(SourceType.YONHAP_RSS, *items.toTypedArray()),
                    feedOf(SourceType.DART, d1, d2),
                ),
                articles,
            ).collect()
        assertEquals(6, report.saved)
        assertEquals(0, report.merged)
        assertTrue(articles.aliases.isEmpty())
    }

    @Test
    fun storedDisclosureIsNotAMergeTargetEither() {
        val articles = FakeArticles()
        service(listOf(feedOf(SourceType.DART, copy("dart:1", SourceType.DART, kind = ArticleKind.DISCLOSURE))), articles).collect()
        val report =
            service(
                listOf(feedOf(SourceType.DART, copy("dart:2", SourceType.DART, kind = ArticleKind.DISCLOSURE))),
                articles,
            ).collect()
        assertEquals(1, report.saved)
        assertEquals(2, articles.saved.size)
    }

    @Test
    fun failedFeedKeepsItsCursorWhileOthersAreMergedAndAdvance() {
        val state = FakeState(startedAt = now)
        val articles = FakeArticles()
        val bad = FakeFeed(sourceType = SourceType.KIS_NEWS_US, failure = IllegalStateException("boom"))
        val feeds = listOf(feedOf(SourceType.KIS_NEWS_KR, kis1), bad, feedOf(SourceType.YONHAP_RSS, yonhap))
        val report = service(feeds, articles, state).collect()
        assertEquals(null, state.cursors[SourceType.KIS_NEWS_US])
        assertEquals(now, state.cursors.getValue(SourceType.KIS_NEWS_KR).lastCollectedUntil)
        assertEquals(now, state.cursors.getValue(SourceType.YONHAP_RSS).lastCollectedUntil)
        assertEquals(listOf(SourceType.KIS_NEWS_US), report.skippedFeeds)
        assertEquals(1, report.saved)
        assertEquals(1, report.merged)
    }

    @Test
    fun aliasKeyTakenMeanwhileIsCountedAsDuplicateAndTheRestContinue() {
        val articles = FakeArticles(takenMeanwhile = setOf("kis-kr:2"))
        val other = copy("kis-kr:9", SourceType.KIS_NEWS_KR, title = "다른 기사")
        val feeds = listOf(feedOf(SourceType.KIS_NEWS_KR, kis1, kis2, other), feedOf(SourceType.YONHAP_RSS, yonhap))
        val report = service(feeds, articles).collect()
        assertEquals(2, report.saved)
        assertEquals(1, report.merged)
        assertEquals(1, report.skippedDuplicates)
        assertEquals(0, report.failed)
        assertEquals(listOf(ExternalKey("https://yna.example/1")), articles.aliases.map { it.externalKey })
    }

    @Test
    fun lateCopiesThatCannotBeAttachedAreCountedAndTheRestContinue() {
        val articles = FakeArticles()
        service(listOf(feedOf(SourceType.KIS_NEWS_KR, kis1)), articles).collect()
        val failing = FakeArticles(failAttach = true).also { it.saved += articles.saved }
        val other = copy("y:other", SourceType.YONHAP_RSS, title = "다른 기사")
        val report = service(listOf(feedOf(SourceType.YONHAP_RSS, yonhap, other)), failing).collect()
        assertEquals(1, report.failed)
        assertEquals(1, report.saved)
        assertEquals(0, report.merged)
        assertTrue(failing.aliases.isEmpty())
    }

    @Test
    fun whenTheMergedRowCannotBeSavedItsCopiesAreNotRemembered() {
        val articles = FakeArticles(rejects = setOf("kis-kr:1"))
        val feeds = listOf(feedOf(SourceType.KIS_NEWS_KR, kis1, kis2), feedOf(SourceType.YONHAP_RSS, yonhap))
        val report = service(feeds, articles).collect()
        assertEquals(0, report.saved)
        assertEquals(0, report.merged)
        assertEquals(3, report.failed)
        assertTrue(articles.aliases.isEmpty())
    }

    @Test
    fun sameExternalKeyFromTwoFeedsIsADuplicateNotAMerge() {
        val articles = FakeArticles()
        val report = service(listOf(feedOf(SourceType.KIS_NEWS_KR, kis1), feedOf(SourceType.KIS_NEWS_US, kis1)), articles).collect()
        assertEquals(1, report.saved)
        assertEquals(1, report.skippedDuplicates)
        assertEquals(0, report.merged)
    }
}
