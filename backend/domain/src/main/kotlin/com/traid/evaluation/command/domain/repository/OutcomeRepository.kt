package com.traid.evaluation.command.domain.repository

import com.traid.evaluation.command.domain.entity.Outcome
import java.util.UUID

interface OutcomeRepository {
    /** judgmentId가 같은 결과가 있으면 덮어쓴다. */
    fun save(outcome: Outcome)

    fun findByJudgmentIds(ids: Collection<UUID>): List<Outcome>
}
