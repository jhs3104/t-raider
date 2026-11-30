package com.traid.evaluation.query

import java.math.BigDecimal

/** ADR-0016 조건 2의 표본: 주 판정자의 채점된 판정 중 확률 기준 이상이고 판단 보류·늦은 판정·소급이 아니며 매매 가능한 것만. 수익률은 소수 비율(0.01 = 1%)이다. */
data class GoLiveSampleView(
    val scored: Int,
    val meanNetExcess5d: BigDecimal?,
    /** 95% 신뢰구간(평균 ± 1.96 × 표준오차)의 하한. 표본이 둘보다 적으면 null. */
    val ci95LowerNetExcess5d: BigDecimal?,
    val distinctSymbols: Int,
    val distinctDays: Int,
)

interface GoLiveSampleQuery {
    /** 비용 가정은 왕복 퍼센트(0.3 = 0.3%)다. */
    fun primaryModelSample(
        modelId: String,
        minProbability: BigDecimal,
        costKrPct: BigDecimal,
        costUsPct: BigDecimal,
    ): GoLiveSampleView

    /** ADR-0021 11절 조건 2b: 그 모델·프롬프트 버전의 채점된 buy 의견(5거래일), 확률 기준 이상, 판단 보류·늦음 아님. */
    fun opinionSample(
        modelId: String,
        promptVersion: String,
        minProbability: BigDecimal,
        costKrPct: BigDecimal,
        costUsPct: BigDecimal,
    ): GoLiveSampleView = GoLiveSampleView(0, null, null, 0, 0)
}
