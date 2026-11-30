package com.traid.account.query

import com.traid.common.Symbol
import java.time.Instant

data class DrawingPointView(
    val time: Instant,
    val price: Double,
)

data class ChartDrawingView(
    val id: String,
    val kind: String,
    val interval: String,
    val price: Double?,
    val from: DrawingPointView?,
    val to: DrawingPointView?,
    val createdAt: Instant,
)

interface ChartDrawingQuery {
    fun drawings(
        symbol: Symbol,
        interval: String,
    ): List<ChartDrawingView>
}
