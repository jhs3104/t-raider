package com.traid.judgment.command.domain

import java.util.UUID

interface JudgmentRepository {
    fun exists(
        articleId: UUID,
        target: JudgmentTarget,
        modelId: String,
        promptVersion: String,
    ): Boolean

    fun save(j: Judgment)

    fun findByArticleIds(ids: Collection<UUID>): List<Judgment>
}
