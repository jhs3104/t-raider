package com.traid.evaluation.query

import java.math.BigDecimal

/**
 * 실거래 통과 기준(ADR-0016 조건 2)의 표본. 주 판정자의 채점된 판정 중 확률 기준 이상이고 판단 보류, 늦은 판정, 소급이 아니며
 * 매매 가능한 것만 센다. 수익률은 소수 비율(0.01 = 1%)이다.
 */
data class GoLiveSampleView(
    /** 5거래일 초과수익이 채점된 판정 수. */
    val scored: Int,
    /** 비용 가정을 뺀 5거래일 초과수익 평균. 표본이 없으면 null. */
    val meanNetExcess5d: BigDecimal?,
    /** 95% 신뢰구간(평균 +- 1.96 x 표준오차)의 하한. 표본이 둘보다 적으면 null. */
    val ci95LowerNetExcess5d: BigDecimal?,
    /** 표본이 몰렸는지 보려고 함께 낸다. */
    val distinctSymbols: Int,
    val distinctDays: Int,
)

interface GoLiveSampleQuery {
    /** 비용 가정은 왕복 퍼센트(0.3 = 0.3%)이고 시장별로 받는다. */
    fun primaryModelSample(
        modelId: String,
        minProbability: BigDecimal,
        costKrPct: BigDecimal,
        costUsPct: BigDecimal,
    ): GoLiveSampleView

    /**
     * 조건 2b의 표본 (ADR-0021 11절): 그 모델·프롬프트 버전의 채점된 buy 의견(5거래일), 확률 기준 이상, 판단 보류·늦음 아님.
     * 한 사건 묶음에 의견 하나라서 따로 거르지 않는다. `agent_outcome`에서 센다. 기본 구현은 표본이 없다.
     */
    fun opinionSample(
        modelId: String,
        promptVersion: String,
        minProbability: BigDecimal,
        costKrPct: BigDecimal,
        costUsPct: BigDecimal,
    ): GoLiveSampleView = GoLiveSampleView(0, null, null, 0, 0)
}
