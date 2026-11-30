package com.traid.market.query

import java.math.BigDecimal
import java.time.Instant

/** 지표 이력 한 점. indicatorId는 지수판은 IndexId 이름, 글로벌 지표는 "global:" + GlobalIndicatorId 이름. */
data class IndicatorObservationView(
    val indicatorId: String,
    val observedAt: Instant,
    val value: BigDecimal,
    val changeRate: BigDecimal?,
    val source: String,
)

/** 시점 조회. 규칙과 백테스트가 "그때 값이 얼마였나"를 묻는다. */
interface IndicatorHistoryQuery {
    /** at 이전(같은 시각 포함)의 가장 늦은 점. 없으면 null. */
    fun latestAtOrBefore(
        id: String,
        at: Instant,
    ): IndicatorObservationView?

    /** from 이상 to 이하, 오래된 것부터. */
    fun between(
        id: String,
        from: Instant,
        to: Instant,
    ): List<IndicatorObservationView>
}
