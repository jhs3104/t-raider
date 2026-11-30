package com.traid.insight.command.application

import com.traid.common.Symbol
import com.traid.insight.command.domain.repository.ThemeAssignmentRepository
import com.traid.insight.command.domain.vo.ImpactDirection
import com.traid.insight.command.domain.vo.ThemeMetrics
import com.traid.insight.query.ThemeRow
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.VerdictView
import com.traid.news.query.ArticleQuery
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** 테마별 최근 7일 기사 수, 직전 7일 대비 증감, 호재 비율(기본 판정 모델, 판단 보류 제외), 대표 종목. */
class ThemeBoardUseCase(
    private val catalog: ThemeCatalog,
    private val assignments: ThemeAssignmentRepository,
    private val articles: ArticleQuery,
    private val judgments: JudgmentQuery,
    private val clock: Clock = Clock.systemUTC(),
) {
    fun board(now: Instant = clock.instant()): List<ThemeRow> {
        val weekAgo = now.minus(WEEK)
        val all = assignments.assignmentsSince(now.minus(WEEK.multipliedBy(2))).filter { it.publishedAt < now }
        val last7ByTheme = all.filter { it.publishedAt >= weekAgo }.groupBy { it.themeId }
        val priorCount = all.filter { it.publishedAt < weekAgo }.groupingBy { it.themeId }.eachCount()
        val recentIds =
            last7ByTheme.values
                .flatten()
                .map { it.articleId }
                .toSet()
        val articleById = articles.byIds(recentIds).associateBy { it.id }
        val primary = judgments.primaryModelId()
        val judged = judgments.forArticles(recentIds)

        return catalog
            .themes()
            .map { theme ->
                val mine = last7ByTheme[theme.id].orEmpty().map { it.articleId }.distinct()
                val directions =
                    mine
                        .flatMap { judged[it].orEmpty() }
                        .filter { it.modelId == primary && !it.withheld }
                        .map { it.verdict.toDirection() }
                val frequent =
                    mine
                        .flatMap { articleById[it]?.symbols.orEmpty() }
                        .groupingBy { it }
                        .eachCount()
                        .entries
                        .sortedWith(compareByDescending<Map.Entry<Symbol, Int>> { it.value }.thenBy { it.key.value })
                        .take(TOP_SYMBOLS)
                        .map { it.key }
                val metrics = ThemeMetrics(last7 = mine.size, prior7 = priorCount[theme.id] ?: 0, directions = directions)
                ThemeRow(
                    themeId = theme.id,
                    name = theme.name,
                    articles7d = mine.size,
                    growth = metrics.growth,
                    positiveRatio = metrics.positiveRatio,
                    symbols = (theme.symbols + frequent).distinct(),
                )
            }.sortedWith(compareByDescending<ThemeRow> { it.articles7d }.thenBy { it.name })
    }

    private fun VerdictView.toDirection() =
        when (this) {
            VerdictView.POSITIVE -> ImpactDirection.POSITIVE
            VerdictView.NEGATIVE -> ImpactDirection.NEGATIVE
            VerdictView.NEUTRAL -> ImpactDirection.NEUTRAL
        }

    private companion object {
        val WEEK: Duration = Duration.ofDays(7)
        const val TOP_SYMBOLS = 5
    }
}
