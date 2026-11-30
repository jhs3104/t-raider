package com.traid.insight.infra.query

import com.traid.insight.command.application.ThemeBoardService
import com.traid.insight.command.domain.entity.ThemeCandidate
import com.traid.insight.command.domain.repository.BriefingRepository
import com.traid.insight.command.domain.repository.ThemeCandidateRepository
import com.traid.insight.query.BriefingView
import com.traid.insight.query.InsightQuery
import com.traid.insight.query.ThemeCandidateView
import com.traid.insight.query.ThemeRow
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class InsightQueryAdapter(
    private val board: ThemeBoardService,
    private val briefings: BriefingRepository,
    private val candidates: ThemeCandidateRepository,
) : InsightQuery {
    override fun themeBoard(now: Instant): List<ThemeRow> = board.board(now)

    override fun briefings(): List<BriefingView> =
        briefings.latestPerCategory().sortedBy { it.category.ordinal }.map {
            BriefingView(
                category = it.category.name,
                categoryLabel = it.category.label,
                summary = it.summary,
                krImpact = it.krImpact.name,
                usImpact = it.usImpact.name,
                sourceArticleIds = it.sourceArticleIds,
                generatedAt = it.generatedAt,
                modelId = it.modelId,
            )
        }

    override fun candidates(): List<ThemeCandidateView> =
        candidates
            .findByStatus(ThemeCandidate.Status.entries.toSet() - ThemeCandidate.Status.REJECTED)
            .map { ThemeCandidateView(it.name, it.firstSeenAt, it.articleCount, it.status.name) }
}
