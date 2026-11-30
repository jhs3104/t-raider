package com.traid.news.command.application

import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.entity.CollectionCursor
import com.traid.news.command.domain.entity.CollectionGap
import com.traid.news.command.domain.repository.ArticleRepository
import com.traid.news.command.domain.repository.CollectionStateRepository
import com.traid.news.command.domain.service.SameArticleService
import com.traid.news.command.domain.vo.SourceType
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class CollectionReport(
    val saved: Int,
    val skippedDuplicates: Int,
    val gaps: Int,
    val skippedFeeds: List<SourceType>,
    /** 저장하다 실패한 기사 수. 실패한 기사는 건너뛰고 커서는 그대로 나아간다. */
    val failed: Int = 0,
    /** 새 줄 없이 같은 기사의 다른 출처로 기억한 사본 수(ADR-0025). */
    val merged: Int = 0,
)

class CollectArticlesUseCase(
    private val feeds: List<ArticleFeed>,
    private val targets: CollectionTargetProvider,
    private val articles: ArticleRepository,
    private val state: CollectionStateRepository,
    private val clock: Clock,
    private val initialLookback: Duration = Duration.ofHours(24),
) {
    private val log = LoggerFactory.getLogger(CollectArticlesUseCase::class.java)

    private class Fetched(
        val sourceType: SourceType,
        val from: Instant,
        val result: FeedResult,
    )

    /** 켜진 출처를 모두 받은 뒤, 외부 키가 같은 것은 버리고 다른 출처에서 온 같은 기사는 한 줄로 합쳐 저장한다(ADR-0025). */
    fun collect(): CollectionReport {
        val now = clock.instant()
        val operationStartedAt = state.operationStartedAt()
        val ordered = targets.targets().sortedBy { it.priority.ordinal }
        var saved = 0
        var duplicates = 0
        var gaps = 0
        var failed = 0
        var merged = 0
        val skipped = mutableListOf<SourceType>()
        val fetched = mutableListOf<Fetched>()

        for (feed in feeds) {
            if (!feed.enabled) {
                skipped += feed.sourceType
                continue
            }
            val from = state.cursor(feed.sourceType)?.lastCollectedUntil ?: now.minus(initialLookback)
            try {
                fetched += Fetched(feed.sourceType, from, feed.fetch(from, now, ordered))
            } catch (e: Exception) {
                log.warn("Feed {} failed; cursor not advanced", feed.sourceType, e)
                skipped += feed.sourceType
            }
        }

        // 외부 키가 같은 것은 하나만 남긴다. 우선순위가 높은 것, 같으면 먼저 받은 것.
        val best = LinkedHashMap<String, RawArticle>()
        for (item in fetched.flatMap { it.result.items }) {
            val existing = best[item.externalKey.value]
            if (existing == null) {
                best[item.externalKey.value] = item
            } else {
                duplicates++
                if (item.targetPriority.ordinal < existing.targetPriority.ordinal) {
                    best[item.externalKey.value] = item
                }
            }
        }
        val known = articles.existingKeys(best.values.map { it.externalKey })
        val fresh =
            best.values.filter { item ->
                (item.externalKey !in known).also { if (!it) duplicates++ }
            }

        val groups = SameArticleService.group(fresh.map { it.toArticle(now, it.publishedAt < operationStartedAt) })
        val stored =
            SameArticleService.pickStored(
                articles.findSameArticleCandidates(groups.mapNotNull { SameArticleService.keyOf(it.first()) }),
            )
        for (group in groups) {
            val storedId = SameArticleService.keyOf(group.first())?.let { stored[it] }
            // 한 건 때문에 나머지와 커서를 잃지 않는다. 기사 내용은 로그에 남기지 않는다.
            try {
                if (storedId != null) {
                    val late = SameArticleService.attachLate(storedId, group)
                    val added = articles.attachAliases(storedId, late)
                    merged += added
                    duplicates += late.size - added
                } else {
                    val m = SameArticleService.merge(group)
                    val added = articles.save(m.article, m.aliases)
                    saved++
                    merged += added
                    duplicates += m.aliases.size - added
                }
            } catch (e: Exception) {
                log.warn("Feed {} article could not be saved; skipped: {}", group.first().sourceType, e.javaClass.simpleName)
                failed += group.size
            }
        }

        for (f in fetched) {
            for (t in f.result.truncated) {
                state.saveGap(CollectionGap(f.sourceType, t.query, f.from, t.oldestReached, t.reason))
                gaps++
            }
            state.saveCursor(CollectionCursor(f.sourceType, now))
        }
        return CollectionReport(saved, duplicates, gaps, skipped, failed, merged)
    }

    private fun RawArticle.toArticle(
        collectedAt: Instant,
        backfill: Boolean,
    ) = Article(
        id = UUID.randomUUID(),
        sourceType = sourceType,
        externalKey = externalKey,
        kind = kind,
        title = title,
        summary = summary,
        url = url,
        publisher = publisher,
        publishedAt = publishedAt,
        collectedAt = collectedAt,
        symbols = symbols,
        market = market,
        language = language,
        backfill = backfill,
        targetPriority = targetPriority,
    )

    companion object {
        const val GAP_TRUNCATED = "TRUNCATED"
        const val GAP_RATIONED = "RATIONED"
    }
}
