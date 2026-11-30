package com.traid.evaluation.query

import java.math.BigDecimal

data class ChartAccuracyRow(
    val modelId: String,
    val judged: Int,
    val hits: Int,
    val hitRate: BigDecimal?,
    val withheld: Int,
)

/** 기사 판정 통계와 섞지 않는다. */
interface ChartAccuracyQuery {
    fun byModel(): List<ChartAccuracyRow>
}
