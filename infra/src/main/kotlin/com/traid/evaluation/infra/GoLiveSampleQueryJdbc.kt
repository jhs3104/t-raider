package com.traid.evaluation.infra

import com.traid.evaluation.command.domain.SampleStats
import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.GoLiveSampleView
import com.traid.judgment.query.JudgmentQuery
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * 채점된 판정(outcome, 평가 컨텍스트의 표)에서 표본을 모은다. 종목은 판정 컨텍스트의 공개 조회([JudgmentQuery])로 붙이고
 * judgment 표를 직접 읽지 않는다. 소급 판정은 결과 자체를 만들지 않으므로 outcome에 들어오지 않는다.
 * 평균과 신뢰구간은 평가 도메인의 [SampleStats]가 계산한다.
 */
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
        // 소급 판정은 결과가 만들어지지 않지만, 판정 쪽 표시도 한 번 더 확인한다.
        val kept = rows.filter { views[it.id]?.backfill != true }
        if (kept.isEmpty()) return GoLiveSampleView(0, null, null, 0, 0)
        val net = kept.map { SampleStats.netOfCost(it.excess, if (it.market == "US") costUsPct else costKrPct) }
        val summary = SampleStats.summarize(net)
        return GoLiveSampleView(
            summary.n,
            summary.mean,
            summary.ci95Lower,
            kept.mapNotNull { views[it.id]?.targetSymbol?.value }.distinct().size,
            kept.map { it.day }.distinct().size,
        )
    }

    /** 판정 컨텍스트의 공개 조회로 판정 ID의 판정을 찾는다. */
    private fun viewsOf(ids: Set<UUID>) =
        judgments
            .all(Instant.EPOCH, Instant.now().plusSeconds(60))
            .filter { it.id in ids }
            .associateBy { it.id }
}
