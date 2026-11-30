package com.traid.evaluation.command.domain

import java.util.UUID

interface OutcomeRepository {
    /** judgmentId가 같은 결과가 있으면 덮어쓴다. */
    fun save(outcome: Outcome)

    fun findByJudgmentIds(ids: Collection<UUID>): List<Outcome>
}
