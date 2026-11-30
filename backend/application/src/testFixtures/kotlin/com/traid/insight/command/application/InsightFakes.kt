package com.traid.insight.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.insight.command.domain.entity.GeopoliticsBriefing
import com.traid.insight.command.domain.entity.ThemeAssignment
import com.traid.insight.command.domain.entity.ThemeCandidate
import com.traid.insight.command.domain.repository.BriefingRepository
import com.traid.insight.command.domain.repository.ThemeAssignmentRepository
import com.traid.insight.command.domain.repository.ThemeCandidateRepository
import com.traid.insight.command.domain.vo.Theme
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import java.time.Instant
import java.util.UUID

val NOW: Instant = Instant.parse("2026-11-07T03:00:00Z")

fun article(
    title: String = "t",
    priority: TargetPriorityView = TargetPriorityView.WATCHLIST,
    publishedAt: Instant = NOW.minusSeconds(3600),
    symbols: Set<String> = emptySet(),
) = ArticleView(
    id = UUID.randomUUID(),
    title = title,
    summary = "s",
    url = "https://example.com/$title",
    sourceType = SourceTypeView.NAVER_NEWS,
    publisher = "p",
    publishedAt = publishedAt,
    symbols = symbols.map { Symbol(it) }.toSet(),
    market = Market.KR,
    language = LanguageView.KO,
    backfill = false,
    targetPriority = priority,
)

class FakeArticles(
    var list: List<ArticleView>,
) : ArticleQuery {
    var calls = 0

    override fun recentCandidates(
        since: Instant,
        limit: Int,
    ): List<ArticleView> {
        calls++
        return list.filter { it.publishedAt >= since }.sortedByDescending { it.publishedAt }.take(limit)
    }

    override fun byIds(ids: Collection<UUID>) = list.filter { it.id in ids }

    override fun recent(
        filter: ArticleFilter,
        page: Int,
        size: Int,
    ) = list
}

class FakeAssignments : ThemeAssignmentRepository {
    val marked = mutableSetOf<Pair<UUID, String>>()
    val assignments = mutableListOf<ThemeAssignment>()

    override fun classifiedIds(
        ids: Collection<UUID>,
        promptVersion: String,
    ) = ids.filter { it to promptVersion in marked }.toSet()

    override fun saveClassification(
        articleId: UUID,
        promptVersion: String,
        publishedAt: Instant,
        themeIds: List<String>,
        at: Instant,
    ) {
        marked += articleId to promptVersion
        assignments.removeAll { it.articleId == articleId }
        themeIds.forEach { assignments += ThemeAssignment(articleId, it, publishedAt) }
    }

    override fun assignmentsSince(since: Instant) = assignments.filter { it.publishedAt >= since }
}

class FakeCandidates : ThemeCandidateRepository {
    val map = linkedMapOf<String, ThemeCandidate>()

    override fun upsertProposed(
        name: String,
        now: Instant,
    ) {
        val old = map[name]
        map[name] =
            old?.copy(articleCount = old.articleCount + 1)
                ?: ThemeCandidate(name, now, 1, ThemeCandidate.Status.PROPOSED)
    }

    override fun findByStatus(statuses: Set<ThemeCandidate.Status>) = map.values.filter { it.status in statuses }

    override fun setStatus(
        name: String,
        from: ThemeCandidate.Status,
        to: ThemeCandidate.Status,
    ): Boolean {
        val c = map[name]?.takeIf { it.status == from } ?: return false
        map[name] = c.copy(status = to)
        return true
    }
}

class FakeBriefings : BriefingRepository {
    val saved = mutableListOf<GeopoliticsBriefing>()

    override fun save(b: GeopoliticsBriefing) {
        saved += b
    }

    override fun latestPerCategory() = saved.groupBy { it.category }.map { (_, v) -> v.maxBy { it.generatedAt } }
}

val SEMI = Theme("ai-semiconductor", "AI 반도체", listOf("HBM", "반도체"))
val BATTERY = Theme("battery", "2차전지", listOf("배터리", "2차전지"))
val CATALOG = listOf(SEMI, BATTERY)
