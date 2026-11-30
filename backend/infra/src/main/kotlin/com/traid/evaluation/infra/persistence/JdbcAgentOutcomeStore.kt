package com.traid.evaluation.infra.persistence

import com.traid.evaluation.command.domain.entity.AgentOutcome
import com.traid.evaluation.command.domain.repository.AgentOutcomeRepository
import com.traid.evaluation.command.domain.vo.ScoredVariant
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Date
import java.sql.Timestamp
import java.util.UUID

private const val IN_CHUNK = 500

private fun placeholders(n: Int) = List(n) { "?" }.joinToString(",")

/** 에이전트 채점 표(evaluation 컨텍스트 소유, ADR-0021 9절). 넣기만 한다. */
class JdbcAgentOutcomeStore(
    private val jdbc: JdbcTemplate,
) : AgentOutcomeRepository {
    override fun insert(outcome: AgentOutcome): Boolean {
        val o = outcome
        return try {
            jdbc.update(
                """insert into agent_outcome (message_id, variant, horizon_days, agent, model_id, prompt_version, market, symbol, label, probability,
                       withheld, late, reference_day, reference_price, end_day, return_value, benchmark_return, excess, hit, actionable, evaluated_at)
                   values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                o.messageId,
                o.variant.wire,
                o.horizonDays,
                o.agent.name,
                o.modelId,
                o.promptVersion,
                o.market.name,
                o.symbol,
                o.label,
                o.probability,
                o.withheld,
                o.late,
                Date.valueOf(o.referenceDay),
                o.referencePrice,
                Date.valueOf(o.endDay),
                o.returnValue,
                o.benchmarkReturn,
                o.excess,
                o.hit,
                o.actionable,
                Timestamp.from(o.evaluatedAt),
            ) > 0
        } catch (_: DuplicateKeyException) {
            false
        }
    }

    override fun scoredKeys(messageIds: Collection<UUID>): Set<Triple<UUID, ScoredVariant, Int>> =
        messageIds
            .distinct()
            .chunked(IN_CHUNK)
            .flatMap { chunk ->
                jdbc.query(
                    "select message_id, variant, horizon_days from agent_outcome where message_id in (${placeholders(chunk.size)})",
                    { rs, _ ->
                        val variant = ScoredVariant.entries.first { it.wire == rs.getString(2) }
                        Triple(rs.getObject(1, UUID::class.java), variant, rs.getInt(3))
                    },
                    *chunk.toTypedArray(),
                )
            }.toSet()
}
