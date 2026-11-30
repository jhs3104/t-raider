package com.traid.account.command.application

import com.traid.account.command.domain.entity.ChartDrawing
import com.traid.account.command.domain.repository.ChartDrawingRepository
import com.traid.account.command.domain.vo.DrawingInterval
import com.traid.account.command.domain.vo.DrawingKind
import com.traid.account.command.domain.vo.DrawingPoint
import com.traid.common.Symbol
import java.time.Clock
import java.time.Instant
import java.util.UUID

class ChartDrawingService(
    private val repository: ChartDrawingRepository,
    private val clock: Clock,
) {
    /** 간격 코드(1d, 1m)를 검사해 그대로 돌려준다. 모르는 코드면 IllegalArgumentException. */
    fun requireInterval(code: String): String = interval(code).code

    fun addHorizontal(
        symbol: Symbol,
        intervalCode: String,
        price: Double,
    ) = save(ChartDrawing(UUID.randomUUID(), symbol, interval(intervalCode), DrawingKind.HORIZONTAL, price, null, null, clock.instant()))

    fun addTrend(
        symbol: Symbol,
        intervalCode: String,
        fromTime: Instant,
        fromPrice: Double,
        toTime: Instant,
        toPrice: Double,
    ) = save(
        ChartDrawing(
            UUID.randomUUID(),
            symbol,
            interval(intervalCode),
            DrawingKind.TREND,
            null,
            DrawingPoint(fromTime, fromPrice),
            DrawingPoint(toTime, toPrice),
            clock.instant(),
        ),
    )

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
        intervalCode: String,
    ) = repository.deleteAll(symbol, interval(intervalCode))

    private fun interval(code: String): DrawingInterval =
        DrawingInterval.of(code) ?: throw IllegalArgumentException("interval은 1m 또는 1d만 쓸 수 있습니다")

    private fun save(d: ChartDrawing) {
        repository.save(d)
    }
}
