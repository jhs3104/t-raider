package com.traid.insight.command.application

import com.traid.insight.command.domain.repository.BriefingRepository
import com.traid.insight.command.domain.vo.GeopoliticsCategory
import com.traid.news.query.ArticleQuery
import com.traid.news.query.TargetPriorityView
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration

data class BriefingReport(
    val written: Int,
    val failed: Int,
    /** 연속 실패가 MAX_CONSECUTIVE_FAILURES번 나서 이번 실행을 멈췄으면 true. */
    val stopped: Boolean = false,
)

/** 카테고리마다 최근 24시간 시장 키워드 기사 중 제목에 카테고리 키워드가 있는 최대 15건으로 브리핑을 한 건씩 쓴다. */
class WriteBriefingsUseCase(
    private val articles: ArticleQuery,
    private val writer: BriefingWriter,
    private val briefings: BriefingRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(WriteBriefingsUseCase::class.java)

    fun writePending(): BriefingReport {
        if (!writer.enabled) return BriefingReport(0, 0)
        val recent =
            articles
                .recentCandidates(clock.instant().minus(WINDOW), LIMIT)
                .filter { it.targetPriority == TargetPriorityView.MARKET_KEYWORD }
                .sortedByDescending { it.publishedAt }
        var written = 0
        var failed = 0
        var streak = 0
        for (category in GeopoliticsCategory.entries.filter { it.keywords.isNotEmpty() }) {
            val selected = recent.filter { a -> category.keywords.any { a.title.contains(it, ignoreCase = true) } }.take(MAX_ARTICLES)
            if (selected.isEmpty()) continue
            if (streak >= MAX_CONSECUTIVE_FAILURES) {
                log.warn("Briefings stopped after {} consecutive failures; the rest waits for the next run", streak)
                return BriefingReport(written, failed, stopped = true)
            }
            try {
                writer.write(category, selected)?.let {
                    briefings.save(it)
                    written++
                }
                streak = 0
            } catch (e: Exception) {
                failed++
                streak++
                log.warn("Briefing failed for {}: {}", category, e.javaClass.simpleName)
            }
        }
        return BriefingReport(written, failed)
    }

    private companion object {
        val WINDOW: Duration = Duration.ofHours(24)
        const val LIMIT = 500
        const val MAX_ARTICLES = 15
        const val MAX_CONSECUTIVE_FAILURES = 3
    }
}
