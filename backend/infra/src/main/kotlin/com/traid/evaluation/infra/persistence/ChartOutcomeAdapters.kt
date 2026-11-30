package com.traid.evaluation.infra.persistence

import com.traid.evaluation.command.domain.entity.ChartOutcome
import com.traid.evaluation.command.domain.repository.ChartOutcomeRepository
import com.traid.evaluation.query.ChartAccuracyQuery
import com.traid.evaluation.query.ChartAccuracyRow
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Entity
@Table(name = "chart_judgment_outcome")
class ChartOutcomeEntity(
    @Id
    @Column(name = "judgment_id")
    var judgmentId: UUID,
    @Column(name = "model_id")
    var modelId: String,
    var market: String,
    var probability: BigDecimal,
    var withheld: Boolean,
    @Column(name = "as_of_bar")
    var asOfBar: LocalDate,
    @Column(name = "end_bar")
    var endBar: LocalDate,
    @Column(name = "return_5d")
    var return5d: BigDecimal,
    @Column(name = "benchmark_return_5d")
    var benchmarkReturn5d: BigDecimal,
    @Column(name = "excess_5d")
    var excess5d: BigDecimal,
    var hit: Boolean,
    @Column(name = "evaluated_at")
    var evaluatedAt: Instant,
)

interface ChartOutcomeJpaRepository : JpaRepository<ChartOutcomeEntity, UUID> {
    fun findByJudgmentIdIn(ids: Collection<UUID>): List<ChartOutcomeEntity>
}

@Repository
@Transactional
class ChartOutcomeRepositoryJpa(
    private val jpa: ChartOutcomeJpaRepository,
) : ChartOutcomeRepository {
    /** 판정마다 한 번만 채점한다. 이미 있으면 덮어쓰지 않는다. */
    override fun save(outcome: ChartOutcome) {
        if (jpa.existsById(outcome.judgmentId)) return
        jpa.save(
            ChartOutcomeEntity(
                outcome.judgmentId,
                outcome.modelId,
                outcome.market.name,
                outcome.probability,
                outcome.withheld,
                outcome.asOfBar,
                outcome.endBar,
                outcome.return5d,
                outcome.benchmarkReturn5d,
                outcome.excess5d,
                outcome.hit,
                outcome.evaluatedAt,
            ),
        )
    }

    @Transactional(readOnly = true)
    override fun evaluatedIds(ids: Collection<UUID>): Set<UUID> =
        ids.chunked(IN_CHUNK).flatMap { jpa.findByJudgmentIdIn(it) }.mapTo(HashSet()) { it.judgmentId }

    private companion object {
        const val IN_CHUNK = 500
    }
}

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
