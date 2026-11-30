package com.traid.evaluation.infra.query

import com.traid.evaluation.command.domain.vo.SampleSummary
import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.GoLiveSampleView
import com.traid.judgment.query.JudgmentQuery
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@Repository
class GoLiveSampleQueryJdbc(
    private val jdbc: JdbcTemplate,
    private val judgments: JudgmentQuery,
) : GoLiveSampleQuery {
    private class Row(
        val id: UUID,
        val market: String,
        val excess: BigDecimal,
        val day: LocalDate,
    )

    override fun primaryModelSample(
        modelId: String,
        minProbability: BigDecimal,
        costKrPct: BigDecimal,
        costUsPct: BigDecimal,
    ): GoLiveSampleView {
        val rows =
            jdbc.query(
                """select judgment_id, market, excess_5d, reference_day from outcome
                   where model_id = ? and probability >= ? and withheld = false and late = false
                     and actionable = true and excess_5d is not null""",
                { rs, _ -> Row(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getBigDecimal(3), rs.getDate(4).toLocalDate()) },
                modelId,
                minProbability,
            )
        if (rows.isEmpty()) return GoLiveSampleView(0, null, null, 0, 0)
        val views = viewsOf(rows.map { it.id }.toSet())
        // 소급 판정과 판정을 찾지 못한 행은 표본에서 뺀다.
        val kept = rows.filter { views[it.id]?.backfill == false }
        if (kept.isEmpty()) return GoLiveSampleView(0, null, null, 0, 0)
        val net = kept.map { SampleSummary.netOfCost(it.excess, if (it.market == "US") costUsPct else costKrPct) }
        val summary = SampleSummary.of(net)
        return GoLiveSampleView(
            summary.n,
            summary.mean,
            summary.ci95Lower,
            kept.mapNotNull { views[it.id]?.targetSymbol?.value }.distinct().size,
            kept.map { it.day }.distinct().size,
        )
    }

    /** ADR-0021 11절 조건 2b. 프롬프트 버전이 바뀌면 처음부터 다시 센다. */
    override fun opinionSample(
        modelId: String,
        promptVersion: String,
        minProbability: BigDecimal,
        costKrPct: BigDecimal,
        costUsPct: BigDecimal,
    ): GoLiveSampleView {
        val rows =
            jdbc.query(
                """select market, symbol, excess, reference_day from agent_outcome
                   where agent = 'TRADE_OPINION' and variant = 'main' and horizon_days = 5 and label = 'buy'
                     and model_id = ? and prompt_version = ? and probability >= ? and withheld = false and late = false
                     and excess is not null""",
                { rs, _ -> OpinionRow(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getDate(4).toLocalDate()) },
                modelId,
                promptVersion,
                minProbability,
            )
        if (rows.isEmpty()) return GoLiveSampleView(0, null, null, 0, 0)
        val net = rows.map { SampleSummary.netOfCost(it.excess, if (it.market == "US") costUsPct else costKrPct) }
        val s = SampleSummary.of(net)
        return GoLiveSampleView(s.n, s.mean, s.ci95Lower, rows.map { it.symbol }.distinct().size, rows.map { it.day }.distinct().size)
    }

    private class OpinionRow(
        val market: String,
        val symbol: String,
        val excess: BigDecimal,
        val day: LocalDate,
    )

    private fun viewsOf(ids: Set<UUID>) = judgments.byIds(ids).associateBy { it.id }
}
