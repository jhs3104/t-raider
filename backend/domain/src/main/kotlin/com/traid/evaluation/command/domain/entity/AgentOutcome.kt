package com.traid.evaluation.command.domain.entity

import com.traid.common.Market
import com.traid.evaluation.command.domain.vo.ScoredAgent
import com.traid.evaluation.command.domain.vo.ScoredVariant
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 한 번만 넣고 고치지 않는다. 해당 일봉이 생길 때까지 넣지 않는다. */
data class AgentOutcome(
    val messageId: UUID,
    val variant: ScoredVariant,
    val horizonDays: Int,
    val agent: ScoredAgent,
    val modelId: String,
    val promptVersion: String,
    val market: Market,
    val symbol: String,
    val label: String,
    val probability: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val referenceDay: LocalDate,
    val referencePrice: BigDecimal,
    val endDay: LocalDate,
    val returnValue: BigDecimal?,
    val benchmarkReturn: BigDecimal?,
    val excess: BigDecimal?,
    val hit: Boolean?,
    val actionable: Boolean,
    val evaluatedAt: Instant,
) {
    init {
        require(horizonDays > 0) { "horizon" }
    }

    val key: Triple<UUID, ScoredVariant, Int> get() = Triple(messageId, variant, horizonDays)
}
