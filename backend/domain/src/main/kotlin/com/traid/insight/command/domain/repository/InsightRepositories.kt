package com.traid.insight.command.domain.repository

import com.traid.insight.command.domain.entity.GeopoliticsBriefing
import com.traid.insight.command.domain.entity.ThemeAssignment
import com.traid.insight.command.domain.entity.ThemeCandidate
import java.time.Instant
import java.util.UUID

interface ThemeAssignmentRepository {
    /** 이 프롬프트 버전으로 이미 분류한(매칭 없음 포함) 기사. */
    fun classifiedIds(
        ids: Collection<UUID>,
        promptVersion: String,
    ): Set<UUID>

    /** 분류 표시를 남기고, 그 기사의 기존 배정을 새 배정으로 바꾼다. */
    fun saveClassification(
        articleId: UUID,
        promptVersion: String,
        publishedAt: Instant,
        themeIds: List<String>,
        at: Instant,
    )

    /** 기사 발행 시각이 since 이후인 배정. */
    fun assignmentsSince(since: Instant): List<ThemeAssignment>
}

interface ThemeCandidateRepository {
    /** 없으면 PROPOSED로 만들고, 있으면 기사 수를 1 올린다. 상태는 바꾸지 않는다. */
    fun upsertProposed(
        name: String,
        now: Instant,
    )

    /** 주어진 상태의 후보만. 기사 수 많은 순, 이름 순. 생략하면 전부. */
    fun findByStatus(statuses: Set<ThemeCandidate.Status> = ThemeCandidate.Status.entries.toSet()): List<ThemeCandidate>

    /** 현재 상태가 from일 때만 to로 바꾼다. 바뀌었으면 true. */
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
