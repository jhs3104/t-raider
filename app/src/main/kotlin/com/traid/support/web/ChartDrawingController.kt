package com.traid.support.web

import com.traid.account.command.application.ChartDrawingService
import com.traid.account.command.domain.DrawingInterval
import com.traid.account.command.domain.DrawingPoint
import com.traid.account.query.ChartDrawingQuery
import com.traid.account.query.ChartDrawingView
import com.traid.account.query.DrawingPointView
import com.traid.common.Symbol
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** 사용자가 차트에 직접 그은 선. 종목+봉 간격마다 따로 저장한다. */
@RestController
class ChartDrawingController(
    private val service: ChartDrawingService,
    private val query: ChartDrawingQuery,
) {
    @GetMapping("/api/instruments/{symbol}/drawings")
    fun list(
        @PathVariable symbol: String,
        @RequestParam(defaultValue = "1d") interval: String,
    ): List<ChartDrawingView> = query.drawings(parseSymbol(symbol), parseInterval(interval).code)

    @PostMapping("/api/instruments/{symbol}/drawings")
    @ResponseStatus(HttpStatus.CREATED)
    fun add(
        @PathVariable symbol: String,
        @RequestBody request: DrawingRequest,
    ): List<ChartDrawingView> {
        val sym = parseSymbol(symbol)
        val interval = parseInterval(request.interval.orEmpty())
        try {
            when (request.kind) {
                "HORIZONTAL" -> service.addHorizontal(sym, interval, request.price ?: throw BadRequestException("수평선은 가격이 필요합니다"))
                "TREND" -> service.addTrend(sym, interval, point(request.from), point(request.to))
                else -> throw BadRequestException("kind는 HORIZONTAL 또는 TREND여야 합니다")
            }
        } catch (e: IllegalArgumentException) {
            throw BadRequestException(e.message ?: "선 모양이 올바르지 않습니다")
        }
        return query.drawings(sym, interval.code)
    }

    @DeleteMapping("/api/instruments/{symbol}/drawings/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(
        @PathVariable symbol: String,
        @PathVariable id: String,
    ) = service.remove(parseSymbol(symbol), runCatching { UUID.fromString(id) }.getOrNull() ?: throw BadRequestException("선 번호가 올바르지 않습니다"))

    @DeleteMapping("/api/instruments/{symbol}/drawings")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun clear(
        @PathVariable symbol: String,
        @RequestParam interval: String,
    ) = service.clear(parseSymbol(symbol), parseInterval(interval))

    private fun point(p: DrawingPointView?): DrawingPoint = DrawingPoint((p ?: throw BadRequestException("추세선은 두 점이 필요합니다")).time, p.price)

    private fun parseInterval(raw: String) = DrawingInterval.of(raw) ?: throw BadRequestException("interval은 1m 또는 1d만 쓸 수 있습니다")

    private fun parseSymbol(raw: String): Symbol =
        try {
            Symbol(raw.trim())
        } catch (_: IllegalArgumentException) {
            throw BadRequestException("종목 코드가 올바르지 않습니다")
        }
}
