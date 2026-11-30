package com.traid.insight.command.application

import com.traid.insight.command.domain.repository.ThemeAssignmentRepository
import com.traid.insight.command.domain.repository.ThemeCandidateRepository
import com.traid.news.query.ArticleQuery
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration

data class ClassifyReport(
    val classified: Int,
    val failed: Int,
    /** 연속 실패가 MAX_CONSECUTIVE_FAILURES번 나서 이번 실행을 멈췄으면 true. 남은 기사는 다음 실행에서 분류한다. */
    val stopped: Boolean = false,
)

/** 최근 24시간 기사 중 이 프롬프트 버전으로 아직 분류하지 않은 것을 분류한다. 매칭이 없어도 분류 표시를 남긴다. */
class ClassifyThemesService(
    private val articles: ArticleQuery,
    private val classifier: ThemeClassifier,
    private val catalog: ThemeCatalog,
    private val assignments: ThemeAssignmentRepository,
    private val candidates: ThemeCandidateRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(ClassifyThemesService::class.java)

    fun classifyPending(): ClassifyReport {
        if (!classifier.enabled) return ClassifyReport(0, 0)
        val now = clock.instant()
        val recent = articles.recentCandidates(now.minus(WINDOW), LIMIT)
        val done = assignments.classifiedIds(recent.map { it.id }, classifier.promptVersion)
        val themes = catalog.themes()
        val ids = themes.map { it.id }.toSet()
        val names = themes.map { it.name.lowercase() }.toSet()
        var classified = 0
        var failed = 0
        var streak = 0
        for (article in recent.filter { it.id !in done }) {
            if (streak >= MAX_CONSECUTIVE_FAILURES) {
                log.warn("Theme classification stopped after {} consecutive failures; the rest waits for the next run", streak)
                return ClassifyReport(classified, failed, stopped = true)
            }
            try {
                val result = classifier.classify(article, themes)
                assignments.saveClassification(
                    article.id,
                    classifier.promptVersion,
                    article.publishedAt,
                    result.themeIds.filter { it in ids }.distinct(),
                    now,
                )
                result.candidateName
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && it.length <= NAME_MAX && it.lowercase() !in names }
                    ?.let { candidates.upsertProposed(it, now) }
                classified++
                streak = 0
            } catch (e: Exception) {
                failed++
                streak++
                log.warn("Theme classification failed: {}", e.javaClass.simpleName)
            }
        }
        return ClassifyReport(classified, failed)
    }

    private companion object {
        val WINDOW: Duration = Duration.ofHours(24)
        const val LIMIT = 200
        const val NAME_MAX = 30
        const val MAX_CONSECUTIVE_FAILURES = 3
    }
}
