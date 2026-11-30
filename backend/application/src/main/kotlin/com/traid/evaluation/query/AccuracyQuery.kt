package com.traid.evaluation.query

import java.math.BigDecimal

data class Row(
    val key: String,
    val judged: Int,
    val hits: Int,
    val hitRate: BigDecimal?,
)

data class AccuracySummary(
    /** 판단 보류는 뺀다. */
    val byModel: List<Row>,
    /** 판단 보류도 넣는다. */
    val byProbabilityBucket: List<Row>,
    /** 판단 보류는 뺀다. */
    val byMarket: List<Row>,
    /** 판정이 기준 가격 시각보다 먼저 끝난(매매 가능) 것만. actionable이 null인 옛 행은 뺀다. */
    val actionableByModel: List<Row> = emptyList(),
)

/** 소급 판정은 결과를 만들지 않으므로 여기 들어오지 않는다. */
interface AccuracyQuery {
    fun summary(
        horizon: Int,
        includeLate: Boolean,
    ): AccuracySummary
}
