package com.traid.evaluation.infra.query

import com.traid.evaluation.infra.persistence.ChartOutcomeJpaRepository
import com.traid.evaluation.query.ChartAccuracyQuery
import com.traid.evaluation.query.ChartAccuracyRow
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode

@Repository
@Transactional(readOnly = true)
class ChartAccuracyQueryJpa(
    private val jpa: ChartOutcomeJpaRepository,
) : ChartAccuracyQuery {
    override fun byModel(): List<ChartAccuracyRow> =
        jpa
            .findAll()
            .groupBy { it.modelId }
            .toSortedMap()
            .map { (model, all) ->
                val decided = all.filter { !it.withheld }
                val hits = decided.count { it.hit }
                val rate =
                    if (decided.isEmpty()) {
                        null
                    } else {
                        BigDecimal(
                            hits,
                        ).divide(BigDecimal(decided.size), RATE_SCALE, RoundingMode.HALF_UP)
                    }
                ChartAccuracyRow(model, decided.size, hits, rate, all.size - decided.size)
            }

    private companion object {
        const val RATE_SCALE = 4
    }
}
