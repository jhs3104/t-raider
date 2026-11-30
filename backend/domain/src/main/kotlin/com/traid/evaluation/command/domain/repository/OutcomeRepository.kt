package com.traid.evaluation.command.domain.repository

import com.traid.evaluation.command.domain.entity.Outcome
import java.util.UUID

interface OutcomeRepository {
    fun save(outcome: Outcome)

    fun findByJudgmentIds(ids: Collection<UUID>): List<Outcome>
}
