package com.traid.market.query

import java.math.BigDecimal
import java.time.Instant

/** indicatorId는 지수판은 IndexId 이름, 글로벌 지표는 "global:" + GlobalIndicatorId 이름. */
data class IndicatorObservationView(
    val indicatorId: String,
    val observedAt: Instant,
    val value: BigDecimal,
    val changeRate: BigDecimal?,
    val source: String,
)

interface IndicatorHistoryQuery {
    fun latestAtOrBefore(
        id: String,
        at: Instant,
    ): IndicatorObservationView?

    fun between(
        id: String,
        from: Instant,
        to: Instant,
    ): List<IndicatorObservationView>
}
