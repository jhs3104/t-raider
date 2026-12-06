package com.traid.trading.api.controller

import com.traid.common.Symbol
import com.traid.support.web.assembler.OverviewAssembler
import com.traid.support.web.error.ApiStatusException
import com.traid.support.web.error.BadRequestException
import com.traid.trading.api.dto.BacktestRequest
import com.traid.trading.api.dto.KillSwitchRequest
import com.traid.trading.command.application.BacktestBusy
import com.traid.trading.command.application.BacktestRequestInvalid
import com.traid.trading.command.application.BacktestTimedOut
import com.traid.trading.command.application.BacktestUseCase
import com.traid.trading.command.application.KillSwitchUseCase
import com.traid.trading.query.BacktestSummaryView
import com.traid.trading.query.ClosedTradeView
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.GoLiveGateView
import com.traid.trading.query.LimitsUsageView
import com.traid.trading.query.OrderView
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.PositionView
import com.traid.trading.query.TradingQuery
import com.traid.trading.query.TradingStatusView
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 쓰기는 비상 정지와 백테스트 실행뿐이다. 주문을 내는 API는 없다. */
@RestController
class TradingController(
    private val query: TradingQuery,
    private val killSwitch: KillSwitchUseCase,
    private val backtests: BacktestUseCase,
    private val gate: GoLiveGateQuery,
    private val names: OverviewAssembler,
    private val json: tools.jackson.databind.json.JsonMapper,
) {
    @GetMapping("/api/trading/status")
    fun status(): TradingStatusView = query.status()

    @GetMapping("/api/trading/positions")
    fun positions(
        @RequestParam(required = false) book: String?,
    ): List<PositionView> {
        val list = query.positions(bookOf(book))
        val byName = names.namesOf(list.map { Symbol(it.symbol) }.distinct())
        return list.map { it.copy(name = byName[Symbol(it.symbol)]) }
    }

    @GetMapping("/api/trading/orders")
    fun orders(
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestParam(required = false) book: String?,
    ): List<OrderView> {
        if (limit !in 1..MAX_ORDERS) throw BadRequestException("limit은 1에서 $MAX_ORDERS 사이여야 합니다")
        val list = query.orders(limit, bookOf(book))
        val byName = names.namesOf(list.map { Symbol(it.symbol) }.distinct())
        return list.map { it.copy(name = byName[Symbol(it.symbol)]) }
    }

    @GetMapping("/api/trading/limits")
    fun limits(
        @RequestParam(required = false) book: String?,
    ): LimitsUsageView = query.limitsToday(bookOf(book))

    @GetMapping("/api/trading/closed-trades")
    fun closedTrades(
        @RequestParam(required = false) book: String?,
    ): List<ClosedTradeView> = query.closedTrades(bookOf(book))

    @GetMapping("/api/trading/backtests/latest")
    fun latestBacktest(): ResponseEntity<String> {
        val latest = query.latestBacktest()
        val body = if (latest == null) "null" else json.writeValueAsString(latest)
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body)
    }

    @GetMapping("/api/trading/go-live-gate")
    fun goLiveGate(): GoLiveGateView = gate.gate()

    @PostMapping("/api/trading/kill-switch")
    fun killSwitch(
        @RequestBody body: KillSwitchRequest,
    ): TradingStatusView {
        when (body.action?.trim()?.uppercase()) {
            "PAUSE_ENTRIES" -> killSwitch.pauseEntries()
            "HALT" -> killSwitch.halt()
            "RESUME" -> {
                if (!body.confirm) throw BadRequestException("해제하려면 confirm이 true여야 합니다")
                killSwitch.resume()
            }
            else -> throw BadRequestException("action은 PAUSE_ENTRIES, HALT, RESUME 중 하나여야 합니다")
        }
        return query.status()
    }

    @PostMapping("/api/trading/backtests")
    fun runBacktest(
        @RequestBody body: BacktestRequest,
    ): BacktestSummaryView {
        val from = body.from ?: throw BadRequestException("from이 필요합니다")
        val to = body.to ?: throw BadRequestException("to가 필요합니다")
        try {
            backtests.run(from, to, body.priceOnly, body.symbols.orEmpty(), body.entryPaths, body.exitPolicy, body.chartFilter)
        } catch (e: BacktestRequestInvalid) {
            throw BadRequestException("백테스트 요청이 올바르지 않습니다: ${e.message}")
        } catch (e: BacktestBusy) {
            throw ApiStatusException(HttpStatus.CONFLICT, "백테스트가 이미 돌고 있습니다")
        } catch (e: BacktestTimedOut) {
            throw ApiStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "백테스트가 제한 시간(${e.limit.toMinutes().coerceAtLeast(1)}분) 안에 끝나지 않았습니다. 기간이나 종목 수를 줄이고 다시 시도하세요",
            )
        } catch (e: IllegalStateException) {
            // 메시지에 비밀값을 넣지 않는다.
            throw ApiStatusException(HttpStatus.SERVICE_UNAVAILABLE, "백테스트를 돌릴 수 없습니다: ${e.message}")
        }
        return query.latestBacktest() ?: throw ApiStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "백테스트 결과를 저장하지 못했습니다")
    }

    /** 장부를 적지 않으면 RULES 장부다(ADR-0037). */
    private fun bookOf(raw: String?): PaperBookView {
        if (raw == null) return PaperBookView.RULES
        val name = raw.trim().uppercase()
        return PaperBookView.entries.firstOrNull { it.name == name }
            ?: throw BadRequestException("book은 ${PaperBookView.entries.joinToString(", ")} 중 하나여야 합니다")
    }

    private companion object {
        const val MAX_ORDERS = 200
    }
}
