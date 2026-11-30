package com.traid.support.web

import com.traid.common.Symbol
import com.traid.trading.command.application.BacktestBusy
import com.traid.trading.command.application.BacktestRequestInvalid
import com.traid.trading.command.application.BacktestService
import com.traid.trading.command.application.BacktestTimedOut
import com.traid.trading.command.application.KillSwitchService
import com.traid.trading.query.BacktestSummaryView
import com.traid.trading.query.ClosedTradeView
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.GoLiveGateView
import com.traid.trading.query.LimitsUsageView
import com.traid.trading.query.OrderView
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
import java.time.LocalDate

/** 비상 정지 요청. action은 PAUSE_ENTRIES(신규 매수 중지), HALT(전체 정지), RESUME(해제). RESUME은 confirm이 true여야 한다. */
data class KillSwitchRequest(
    val action: String? = null,
    val confirm: Boolean = false,
)

/** 백테스트 요청. priceOnly가 true면 판정 조건 없이 가격만 쓴다(결과에 그 사실이 남는다). */
data class BacktestRequest(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val priceOnly: Boolean = false,
    /** 비우면 규칙의 범위를 따른다(지수 구성 종목 또는 관심 종목). 적으면 그 종목만 쓴다(최대 30개). */
    val symbols: List<String>? = null,
    /**
     * 이 실행에서 켤 진입 경로의 규칙 ID(예: `entry.judgment_sma`, `entry.breakout`, 백테스트 전용 `entry.rebound`). 적지 않은 경로는 이 실행에서만 끈다. 비우면(null) 규칙 파일대로.
     * 빈 목록과 모르는 ID는 400이다. 규칙 파일과 운영 엔진의 규칙은 바뀌지 않는다.
     */
    val entryPaths: List<String>? = null,
    /** `FIXED`(고정 손절·익절) 또는 `LEVEL`(지지선 손절·저항선 목표). 비우면(null) 규칙 파일대로. 이 실행에만 적용된다. */
    val exitPolicy: String? = null,
    /**
     * 판정 경로의 차트 거름망(ADR-0024)을 이 실행에서만 켜거나(true) 끈다(false). 비우면(null) 규칙 파일대로.
     * 판정 경로를 끈 실행에서 true면 400이다. 결과의 `chartFilter`에 켰는지가 남는다.
     */
    val chartFilter: Boolean? = null,
)

/**
 * 매매 엔진(모의 모드)의 조회와 비상 정지, 백테스트. 쓰기는 비상 정지와 백테스트 실행뿐이고 주문을 내는 길은 없다.
 * trading.query와 application 서비스만 쓴다.
 */
@RestController
class TradingController(
    private val query: TradingQuery,
    private val killSwitch: KillSwitchService,
    private val backtests: BacktestService,
    private val gate: GoLiveGateQuery,
    private val names: OverviewAssembler,
    private val json: tools.jackson.databind.json.JsonMapper,
) {
    @GetMapping("/api/trading/status")
    fun status(): TradingStatusView = query.status()

    @GetMapping("/api/trading/positions")
    fun positions(): List<PositionView> {
        val list = query.positions()
        val byName = names.namesOf(list.map { Symbol(it.symbol) }.distinct())
        return list.map { it.copy(name = byName[Symbol(it.symbol)]) }
    }

    @GetMapping("/api/trading/orders")
    fun orders(
        @RequestParam(defaultValue = "50") limit: Int,
    ): List<OrderView> {
        if (limit !in 1..MAX_ORDERS) throw BadRequestException("limit은 1에서 $MAX_ORDERS 사이여야 합니다")
        val list = query.orders(limit)
        val byName = names.namesOf(list.map { Symbol(it.symbol) }.distinct())
        return list.map { it.copy(name = byName[Symbol(it.symbol)]) }
    }

    @GetMapping("/api/trading/limits")
    fun limits(): LimitsUsageView = query.limitsToday()

    @GetMapping("/api/trading/closed-trades")
    fun closedTrades(): List<ClosedTradeView> = query.closedTrades()

    @GetMapping("/api/trading/backtests/latest")
    fun latestBacktest(): ResponseEntity<String> {
        val latest = query.latestBacktest()
        // 돌린 백테스트가 없으면 200과 JSON null이다(204가 아니다).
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
            // 규칙 파일을 읽지 못했거나 토스 키가 없어 일봉을 받을 수 없다. 메시지에 비밀값은 없다.
            throw ApiStatusException(HttpStatus.SERVICE_UNAVAILABLE, "백테스트를 돌릴 수 없습니다: ${e.message}")
        }
        return query.latestBacktest() ?: throw ApiStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "백테스트 결과를 저장하지 못했습니다")
    }

    private companion object {
        const val MAX_ORDERS = 200
    }
}
