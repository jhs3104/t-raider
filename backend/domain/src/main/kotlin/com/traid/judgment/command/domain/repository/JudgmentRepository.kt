package com.traid.judgment.command.domain.repository

import com.traid.judgment.command.domain.entity.Judgment
import com.traid.judgment.command.domain.vo.JudgmentTarget
import java.util.UUID

interface JudgmentRepository {
    fun judgedPairs(
        articleIds: Collection<UUID>,
        modelId: String,
        promptVersion: String,
    ): Set<Pair<UUID, JudgmentTarget>>

    fun save(j: Judgment)
}
