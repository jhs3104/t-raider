package com.traid.evaluation.command.domain.vo

import java.math.BigDecimal

/** 표본 요약. 수익률은 소수 비율(0.01 = 1%)이다. */
data class SampleSummary(
    val n: Int,
    val mean: BigDecimal?,
    /** 평균의 95% 신뢰구간 하한(평균 - 1.96 x 표준오차). 표본이 둘보다 적으면 null. */
    val ci95Lower: BigDecimal?,
)
