package com.traid.account.command.domain.repository

import com.traid.account.command.domain.entity.ChartDrawing
import com.traid.account.command.domain.vo.DrawingInterval
import com.traid.common.Symbol
import java.util.UUID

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
