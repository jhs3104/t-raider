package com.traid.evaluation.query

import java.math.BigDecimal

data class ChartAccuracyRow(
    val modelId: String,
    /** 판단 보류를 뺀, 평가가 끝난 판정 수. */
    val judged: Int,
    val hits: Int,
    /** judged가 0이면 null. 비율(0.5 = 50%). */
    val hitRate: BigDecimal?,
    /** 평가가 끝난 판정 중 판단 보류인 것(적중률에는 넣지 않고 수만 센다). */
    val withheld: Int,
)

/** 차트 판정 적중률. 기사 판정 통계와 섞지 않는다. */
interface ChartAccuracyQuery {
    fun byModel(): List<ChartAccuracyRow>
}
