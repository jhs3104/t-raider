package com.traid.evaluation.infra.persistence

import com.traid.common.Market
import com.traid.evaluation.command.domain.entity.Outcome
import com.traid.evaluation.command.domain.repository.OutcomeRepository
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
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
