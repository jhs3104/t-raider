package com.traid.evaluation.query

import java.math.BigDecimal

data class Row(
    val key: String,
    val judged: Int,
    val hits: Int,
    /** judged가 0이면 null. 비율(0.5 = 50%). */
    val hitRate: BigDecimal?,
)

data class AccuracySummary(
    /** 판단 보류는 뺀다. */
    val byModel: List<Row>,
    /** 판단 보류도 넣는다. 0.5-0.6 ... 0.9-1.0, 0.5 미만이 있으면 맨 앞에 0.0-0.5. */
    val byProbabilityBucket: List<Row>,
    /** 판단 보류는 뺀다. */
    val byMarket: List<Row>,
    /** byModel과 같은 기준에서 판정이 기준 가격 시각보다 먼저 끝난(매매 가능) 것만. actionable이 null인 옛 행은 뺀다. */
    val actionableByModel: List<Row> = emptyList(),
)

/** 적중률 집계. 소급 판정은 결과 자체를 만들지 않으므로 들어오지 않는다. */
interface AccuracyQuery {
    /** horizon은 1 또는 5(거래일). 그 horizon의 결과가 아직 없는 판정은 세지 않는다. */
    fun summary(
        horizon: Int,
        includeLate: Boolean,
    ): AccuracySummary
}
