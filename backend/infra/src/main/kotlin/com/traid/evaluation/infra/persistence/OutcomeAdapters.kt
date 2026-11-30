package com.traid.evaluation.infra.persistence

import com.traid.common.Market
import com.traid.evaluation.command.domain.entity.Outcome
import com.traid.evaluation.command.domain.repository.OutcomeRepository
import com.traid.evaluation.query.AccuracyQuery
import com.traid.evaluation.query.AccuracySummary
import com.traid.evaluation.query.Row
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

interface OutcomeJpaRepository : JpaRepository<OutcomeEntity, UUID> {
    fun findByJudgmentIdIn(ids: Collection<UUID>): List<OutcomeEntity>
}

@Repository
@Transactional
class OutcomeRepositoryJpa(
    private val jpa: OutcomeJpaRepository,
) : OutcomeRepository {
    override fun save(outcome: Outcome) {
        jpa.save(outcome.toEntity())
    }

    @Transactional(readOnly = true)
    override fun findByJudgmentIds(ids: Collection<UUID>): List<Outcome> =
        if (ids.isEmpty()) emptyList() else ids.chunked(IN_CHUNK).flatMap { jpa.findByJudgmentIdIn(it) }.map { it.toDomain() }

    private companion object {
        const val IN_CHUNK = 500
    }
}

@Repository
@Transactional(readOnly = true)
class AccuracyQueryJpa(
    private val jpa: OutcomeJpaRepository,
) : AccuracyQuery {
    override fun summary(
        horizon: Int,
        includeLate: Boolean,
    ): AccuracySummary {
        require(horizon == 1 || horizon == 5) { "horizon must be 1 or 5" }
        val hits =
            jpa
                .findAll()
                .filter { includeLate || !it.late }
                .mapNotNull { e -> (if (horizon == 1) e.hit1d else e.hit5d)?.let { Judged(e, it) } }
        val decided = hits.filter { !it.entity.withheld }
        return AccuracySummary(
            byModel = rows(decided.groupBy { it.entity.modelId }),
            byProbabilityBucket = buckets(hits),
            byMarket = rows(decided.groupBy { it.entity.market }),
            actionableByModel = rows(decided.filter { it.entity.actionable == true }.groupBy { it.entity.modelId }),
        )
    }

    private class Judged(
        val entity: OutcomeEntity,
        val hit: Boolean,
    )

    private fun rows(groups: Map<String, List<Judged>>): List<Row> = groups.toSortedMap().map { (k, v) -> row(k, v) }

    private fun buckets(all: List<Judged>): List<Row> {
        val grouped = all.groupBy { bucketOf(it.entity.probability) }
        val keys = BUCKETS.filter { it in grouped || it != LOW_BUCKET }
        return keys.map { row(it, grouped[it].orEmpty()) }
    }

    private fun row(
        key: String,
        v: List<Judged>,
    ): Row {
        val hits = v.count { it.hit }
        val rate = if (v.isEmpty()) null else BigDecimal(hits).divide(BigDecimal(v.size), RATE_SCALE, RoundingMode.HALF_UP)
        return Row(key, v.size, hits, rate)
    }

    private fun bucketOf(p: BigDecimal): String =
        when {
            p < BigDecimal("0.5") -> LOW_BUCKET
            p < BigDecimal("0.6") -> "0.5-0.6"
            p < BigDecimal("0.7") -> "0.6-0.7"
            p < BigDecimal("0.8") -> "0.7-0.8"
            p < BigDecimal("0.9") -> "0.8-0.9"
            else -> "0.9-1.0"
        }

    private companion object {
        const val LOW_BUCKET = "0.0-0.5"
        const val RATE_SCALE = 4
        val BUCKETS = listOf(LOW_BUCKET, "0.5-0.6", "0.6-0.7", "0.7-0.8", "0.8-0.9", "0.9-1.0")
    }
}

private fun Outcome.toEntity() =
    OutcomeEntity(
        judgmentId = judgmentId,
        modelId = modelId,
        market = market.name,
        probability = probability,
        withheld = withheld,
        late = late,
        referenceDay = referenceDay,
        referencePrice = referencePrice,
        return1d = return1d,
        return5d = return5d,
        excess1d = excess1d,
        excess5d = excess5d,
        hit1d = hit1d,
        hit5d = hit5d,
        evaluatedAt = evaluatedAt,
        actionable = actionable,
    )

private fun OutcomeEntity.toDomain() =
    Outcome(
        judgmentId = judgmentId,
        modelId = modelId,
        market = Market.valueOf(market),
        probability = probability,
        withheld = withheld,
        late = late,
        referenceDay = referenceDay,
        referencePrice = referencePrice,
        return1d = return1d,
        return5d = return5d,
        excess1d = excess1d,
        excess5d = excess5d,
        hit1d = hit1d,
        hit5d = hit5d,
        evaluatedAt = evaluatedAt,
        actionable = actionable,
    )
