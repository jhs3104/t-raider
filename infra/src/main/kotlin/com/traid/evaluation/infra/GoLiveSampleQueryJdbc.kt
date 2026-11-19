package com.traid.evaluation.infra

import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.GoLiveSampleView
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.sqrt

@Repository
class GoLiveSampleQueryJdbc(
    private val jdbc: JdbcTemplate,
) : GoLiveSampleQuery {
    private class Row(
        val market: String,
        val excess: BigDecimal,
        val symbol: String,
        val day: java.time.LocalDate,
    )

    override fun primaryModelSample(
        modelId: String,
        minProbability: BigDecimal,
        costKrPct: BigDecimal,
        costUsPct: BigDecimal,
    ): GoLiveSampleView {
        val rows =
            jdbc.query(
                """select o.market, o.excess_5d, j.target_symbol, o.reference_day
                   from outcome o join judgment j on j.id = o.judgment_id
                   where o.model_id = ? and o.probability >= ? and o.withheld = false and o.late = false
                     and o.actionable = true and o.excess_5d is not null and j.backfill = false""",
                { rs, _ -> Row(rs.getString(1), rs.getBigDecimal(2), rs.getString(3), rs.getDate(4).toLocalDate()) },
                modelId,
                minProbability,
            )
        if (rows.isEmpty()) return GoLiveSampleView(0, null, null, 0, 0)
        val hundred = BigDecimal(100)
        val net =
            rows.map {
                val cost = (if (it.market == "US") costUsPct else costKrPct).divide(hundred, MathContext.DECIMAL64)
                it.excess.subtract(cost).toDouble()
            }
        val n = net.size
        val mean = net.average()
        val lower =
            if (n < 2) {
                null
            } else {
                val variance = net.sumOf { (it - mean) * (it - mean) } / (n - 1)
                mean - Z95 * sqrt(variance) / sqrt(n.toDouble())
            }
        return GoLiveSampleView(
            n,
            BigDecimal(mean).setScale(SCALE, RoundingMode.HALF_UP),
            lower?.let { BigDecimal(it).setScale(SCALE, RoundingMode.HALF_UP) },
            rows.map { it.symbol }.distinct().size,
            rows.map { it.day }.distinct().size,
        )
    }

    private companion object {
        const val Z95 = 1.96
        const val SCALE = 6
    }
}
