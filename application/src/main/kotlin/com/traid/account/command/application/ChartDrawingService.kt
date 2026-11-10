package com.traid.account.command.application

import com.traid.account.command.domain.ChartDrawing
import com.traid.account.command.domain.ChartDrawingRepository
import com.traid.account.command.domain.DrawingInterval
import com.traid.account.command.domain.DrawingKind
import com.traid.account.command.domain.DrawingPoint
import com.traid.common.Symbol
import java.time.Clock
import java.util.UUID

class ChartDrawingService(
    private val repository: ChartDrawingRepository,
    private val clock: Clock,
) {
    fun addHorizontal(
        symbol: Symbol,
        interval: DrawingInterval,
        price: Double,
    ): ChartDrawing = save(ChartDrawing(UUID.randomUUID(), symbol, interval, DrawingKind.HORIZONTAL, price, null, null, clock.instant()))

    fun addTrend(
        symbol: Symbol,
        interval: DrawingInterval,
        from: DrawingPoint,
        to: DrawingPoint,
    ): ChartDrawing = save(ChartDrawing(UUID.randomUUID(), symbol, interval, DrawingKind.TREND, null, from, to, clock.instant()))

    fun list(
        symbol: Symbol,
        interval: DrawingInterval,
    ) = repository.find(symbol, interval)

    fun remove(
        symbol: Symbol,
        id: UUID,
    ) = repository.delete(symbol, id)

    fun clear(
        symbol: Symbol,
        interval: DrawingInterval,
    ) = repository.deleteAll(symbol, interval)

    private fun save(d: ChartDrawing): ChartDrawing = d.also(repository::save)
}
