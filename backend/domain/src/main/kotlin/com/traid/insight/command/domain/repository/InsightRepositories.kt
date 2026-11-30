package com.traid.insight.command.domain.repository

import com.traid.insight.command.domain.entity.GeopoliticsBriefing
import com.traid.insight.command.domain.entity.ThemeAssignment
import com.traid.insight.command.domain.entity.ThemeCandidate
import java.time.Instant
import java.util.UUID

interface ThemeAssignmentRepository {
    fun classifiedIds(
        ids: Collection<UUID>,
        promptVersion: String,
    ): Set<UUID>

    fun saveClassification(
        articleId: UUID,
        promptVersion: String,
        publishedAt: Instant,
        themeIds: List<String>,
        at: Instant,
    )

    fun assignmentsSince(since: Instant): List<ThemeAssignment>
}

interface ThemeCandidateRepository {
    fun upsertProposed(
        name: String,
        now: Instant,
    )

    fun findByStatus(statuses: Set<ThemeCandidate.Status> = ThemeCandidate.Status.entries.toSet()): List<ThemeCandidate>

    fun setStatus(
        name: String,
        from: ThemeCandidate.Status,
        to: ThemeCandidate.Status,
    ): Boolean
}

interface BriefingRepository {
    fun save(b: GeopoliticsBriefing)

    fun latestPerCategory(): List<GeopoliticsBriefing>
}
