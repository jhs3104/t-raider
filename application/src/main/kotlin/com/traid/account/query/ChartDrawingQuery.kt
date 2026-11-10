package com.traid.account.query

import com.traid.common.Symbol
import java.time.Instant

data class DrawingPointView(
    val time: Instant,
    val price: Double,
)

/** kind는 HORIZONTAL 또는 TREND. interval은 "1d" 또는 "1m". */
data class ChartDrawingView(
    val id: String,
    val kind: String,
    val interval: String,
    val price: Double?,
    val from: DrawingPointView?,
    val to: DrawingPointView?,
    val createdAt: Instant,
)

/** 사용자가 직접 그은 차트 선. 다른 컨텍스트(차트 해석 등)가 읽는 통로다. */
interface ChartDrawingQuery {
    fun drawings(
        symbol: Symbol,
        interval: String,
    ): List<ChartDrawingView>
}
