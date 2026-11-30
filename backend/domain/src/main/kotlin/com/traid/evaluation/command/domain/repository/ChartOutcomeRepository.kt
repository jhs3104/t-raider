package com.traid.evaluation.command.domain.repository

import com.traid.evaluation.command.domain.entity.ChartOutcome
import java.util.UUID

interface ChartOutcomeRepository {
    fun save(outcome: ChartOutcome)

    fun evaluatedIds(ids: Collection<UUID>): Set<UUID>
}
