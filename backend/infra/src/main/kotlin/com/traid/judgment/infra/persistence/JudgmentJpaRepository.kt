package com.traid.judgment.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant
import java.util.UUID

interface JudgmentJpaRepository : JpaRepository<JudgmentEntity, UUID> {
    fun findByArticleIdInAndModelIdAndPromptVersion(
        articleIds: Collection<UUID>,
        modelId: String,
        promptVersion: String,
    ): List<JudgmentEntity>

    fun findByArticleIdIn(ids: Collection<UUID>): List<JudgmentEntity>

    fun findByJudgedAtGreaterThanEqualAndJudgedAtLessThanOrderByJudgedAtAsc(
        from: Instant,
        to: Instant,
    ): List<JudgmentEntity>
}
