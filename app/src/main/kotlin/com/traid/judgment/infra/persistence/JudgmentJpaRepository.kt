package com.traid.judgment.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant
import java.util.UUID

interface JudgmentJpaRepository : JpaRepository<JudgmentEntity, UUID> {
    fun existsByArticleIdAndTargetSymbolAndTargetMarketAndModelIdAndPromptVersion(
        articleId: UUID,
        targetSymbol: String,
        targetMarket: String,
        modelId: String,
        promptVersion: String,
    ): Boolean

    fun findByArticleIdIn(ids: Collection<UUID>): List<JudgmentEntity>

    fun findByJudgedAtGreaterThanEqualAndJudgedAtLessThanOrderByJudgedAtAsc(
        from: Instant,
        to: Instant,
    ): List<JudgmentEntity>
}
