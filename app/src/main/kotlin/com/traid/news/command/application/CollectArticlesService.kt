package com.traid.news.command.application

import com.traid.news.command.domain.Article
import com.traid.news.command.domain.ArticleRepository
import com.traid.news.command.domain.CollectionCursor
import com.traid.news.command.domain.CollectionGap
import com.traid.news.command.domain.CollectionStateRepository
import com.traid.news.command.domain.SourceType
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.util.UUID

data class CollectionReport(
    val saved: Int,
    val skippedDuplicates: Int,
    val gaps: Int,
    val skippedFeeds: List<SourceType>,
    /** 저장하다 실패한 기사 수. 실패한 기사는 건너뛰고 커서는 그대로 나아간다. */
    val failed: Int = 0,
)

class CollectArticlesService(
    private val feeds: List<ArticleFeed>,
    private val targets: CollectionTargetProvider,
    private val articles: ArticleRepository,
    private val state: CollectionStateRepository,
    private val clock: Clock,
    private val initialLookback: Duration = Duration.ofHours(24),
) {
    private val log = LoggerFactory.getLogger(CollectArticlesService::class.java)

    fun collect(): CollectionReport {
        val now = clock.instant()
        val operationStartedAt = state.operationStartedAt()
        val ordered = targets.targets().sortedBy { it.priority.ordinal }
        var saved = 0
        var duplicates = 0
        var gaps = 0
        var failed = 0
        val skipped = mutableListOf<SourceType>()

        for (feed in feeds) {
            if (!feed.enabled) {
                skipped += feed.sourceType
                continue
            }
            val from = state.cursor(feed.sourceType)?.lastCollectedUntil ?: now.minus(initialLookback)
            val result =
                try {
                    feed.fetch(from, now, ordered)
                } catch (e: Exception) {
                    log.warn("Feed {} failed; cursor not advanced", feed.sourceType, e)
                    skipped += feed.sourceType
                    continue
                }

            val best = LinkedHashMap<String, RawArticle>()
            for (item in result.items) {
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
            for (item in best.values) {
                if (item.externalKey in known) {
                    duplicates++
                    continue
                }
                try {
                    articles.save(item.toArticle(now, item.publishedAt < operationStartedAt))
                    saved++
                } catch (e: Exception) {
                    // 한 건 때문에 나머지와 커서를 잃지 않는다. 기사 내용은 로그에 남기지 않는다.
                    log.warn("Feed {} article could not be saved; skipped: {}", feed.sourceType, e.javaClass.simpleName)
                    failed++
                }
            }
            for (t in result.truncated) {
                state.saveGap(CollectionGap(feed.sourceType, t.query, from, t.oldestReached, t.reason))
                gaps++
            }
            state.saveCursor(CollectionCursor(feed.sourceType, now))
        }
        return CollectionReport(saved, duplicates, gaps, skipped, failed)
    }

    private fun RawArticle.toArticle(
        collectedAt: java.time.Instant,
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
