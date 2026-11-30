package com.traid.account.command.domain

import com.traid.common.Symbol
import java.time.Instant
import java.util.UUID

enum class DrawingKind { HORIZONTAL, TREND }

enum class DrawingInterval(
    val code: String,
) {
    DAILY("1d"),
    MINUTE("1m"),
    ;

    companion object {
        fun of(code: String): DrawingInterval? = entries.firstOrNull { it.code == code }
    }
}

data class DrawingPoint(
    val time: Instant,
    val price: Double,
)

/** 사용자가 차트에 직접 그은 선. 수평선은 price, 추세선은 from·to 두 점. 종목+간격마다 따로 둔다. */
data class ChartDrawing(
    val id: UUID,
    val symbol: Symbol,
    val interval: DrawingInterval,
    val kind: DrawingKind,
    val price: Double?,
    val from: DrawingPoint?,
    val to: DrawingPoint?,
    val createdAt: Instant,
) {
    init {
        when (kind) {
            DrawingKind.HORIZONTAL -> require(price != null && price > 0 && from == null && to == null) { "수평선은 가격 하나가 필요합니다" }
            DrawingKind.TREND ->
                require(price == null && from != null && to != null && from.time != to.time && from.price > 0 && to.price > 0) {
                    "추세선은 시각이 다른 두 점이 필요합니다"
                }
        }
    }
}

interface ChartDrawingRepository {
    fun save(drawing: ChartDrawing)

    /** 만든 순서(오래된 것부터). */
    fun find(
        symbol: Symbol,
        interval: DrawingInterval,
    ): List<ChartDrawing>

    fun delete(
        symbol: Symbol,
        id: UUID,
    )

    fun deleteAll(
        symbol: Symbol,
        interval: DrawingInterval,
    )
}
