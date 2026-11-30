package com.traid.evaluation.infra.query

import com.traid.evaluation.command.domain.service.SampleStats
import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.GoLiveSampleView
import com.traid.judgment.query.JudgmentQuery
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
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
        // 소급 판정은 결과가 만들어지지 않지만, 판정 쪽 표시도 한 번 더 확인한다. 판정을 찾지 못한 행은 소급이 아니라는 것도
        // 종목도 알 수 없으므로 표본에서 뺀다.
        val kept = rows.filter { views[it.id]?.backfill == false }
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

    /**
     * 조건 2b의 표본 (ADR-0021 11절): 채점된 buy 의견(5거래일, main), 그 모델·프롬프트 버전, 확률 기준 이상, 판단 보류·늦음 아님.
     * evaluation 자기 표(`agent_outcome`)에서 센다. 프롬프트 버전이 바뀌면 다른 버전의 줄은 세지 않는다(처음부터 다시 센다).
     */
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
        val net = rows.map { SampleStats.netOfCost(it.excess, if (it.market == "US") costUsPct else costKrPct) }
        val s = SampleStats.summarize(net)
        return GoLiveSampleView(s.n, s.mean, s.ci95Lower, rows.map { it.symbol }.distinct().size, rows.map { it.day }.distinct().size)
    }

    private class OpinionRow(
        val market: String,
        val symbol: String,
        val excess: BigDecimal,
        val day: LocalDate,
    )

    /** 판정 컨텍스트의 공개 조회로 판정 ID의 판정을 찾는다. */
    private fun viewsOf(ids: Set<UUID>) = judgments.byIds(ids).associateBy { it.id }
}
