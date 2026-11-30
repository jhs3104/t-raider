package com.traid.account.infra.query

import com.traid.account.command.application.ChartDrawingService
import com.traid.account.command.domain.vo.DrawingInterval
import com.traid.account.command.domain.vo.DrawingPoint
import com.traid.account.query.ChartDrawingQuery
import com.traid.account.query.ChartDrawingView
import com.traid.account.query.DrawingPointView
import com.traid.common.Symbol
import org.springframework.stereotype.Component

@Component
class ChartDrawingQueryAdapter(
    private val service: ChartDrawingService,
) : ChartDrawingQuery {
    override fun drawings(
        symbol: Symbol,
        interval: String,
    ): List<ChartDrawingView> {
        val i = DrawingInterval.of(interval) ?: return emptyList()
        return service.list(symbol, i).map {
            ChartDrawingView(it.id.toString(), it.kind.name, it.interval.code, it.price, it.from?.view(), it.to?.view(), it.createdAt)
        }
    }

    private fun DrawingPoint.view() = DrawingPointView(time, price)
}
