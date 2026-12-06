package com.traid.trading.api.controller

import com.traid.support.web.error.ApiStatusException
import com.traid.support.web.error.BadRequestException
import com.traid.trading.api.dto.DisclosureCountRequest
import com.traid.trading.api.dto.DisclosureScoreRequest
import com.traid.trading.api.dto.RollingBacktestRequest
import com.traid.trading.api.dto.SignalScoreRequest
import com.traid.trading.command.application.BacktestBusy
import com.traid.trading.command.application.BacktestRequestInvalid
import com.traid.trading.command.application.BacktestTimedOut
import com.traid.trading.command.application.CountDisclosureSignalsUseCase
import com.traid.trading.command.application.DisclosureHistoryUnavailable
import com.traid.trading.command.application.RollingBacktestUseCase
import com.traid.trading.command.application.ScoreChartSignalsUseCase
import com.traid.trading.command.application.ScoreDisclosureSignalsUseCase
import com.traid.trading.query.DisclosureCountView
import com.traid.trading.query.DisclosureScoreView
import com.traid.trading.query.MeasurementQuery
import com.traid.trading.query.RollingBacktestView
import com.traid.trading.query.SignalScoreView
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 신호 채점과 시작일을 옮기는 백테스트(ADR-0033), 공시 종류별 건수 세기와 공시 신호 채점(ADR-0034). 주문을 내지 않는다.
 * 일반 백테스트와 한 번에 하나만 돈다.
 */
@RestController
class BacktestMeasurementController(
    private val scores: ScoreChartSignalsUseCase,
    private val rolling: RollingBacktestUseCase,
    private val disclosures: CountDisclosureSignalsUseCase,
    private val disclosureScores: ScoreDisclosureSignalsUseCase,
    private val query: MeasurementQuery,
    private val json: tools.jackson.databind.json.JsonMapper,
) {
    @PostMapping("/api/trading/backtests/signal-scores")
    fun scoreSignals(
        @RequestBody body: SignalScoreRequest,
    ): SignalScoreView {
        guarded { scores.run(body.from, body.to) }
        return query.latestSignalScore() ?: notStored()
    }

    @GetMapping("/api/trading/backtests/signal-scores/latest")
    fun latestSignalScore(): ResponseEntity<String> = jsonOrNull(query.latestSignalScore())

    @PostMapping("/api/trading/backtests/rolling")
    fun runRolling(
        @RequestBody body: RollingBacktestRequest,
    ): RollingBacktestView {
        guarded { rolling.run(body.from, body.to, body.entryPaths, body.exitPolicy, body.chartFilter, body.marketTrendGate) }
        return query.latestRollingBacktest() ?: notStored()
    }

    @GetMapping("/api/trading/backtests/rolling/latest")
    fun latestRolling(): ResponseEntity<String> = jsonOrNull(query.latestRollingBacktest())

    @PostMapping("/api/trading/backtests/disclosure-counts")
    fun countDisclosures(
        @RequestBody body: DisclosureCountRequest,
    ): DisclosureCountView {
        guarded { disclosures.run(body.from, body.to) }
        return query.latestDisclosureCount() ?: notStored()
    }

    @GetMapping("/api/trading/backtests/disclosure-counts/latest")
    fun latestDisclosureCount(): ResponseEntity<String> = jsonOrNull(query.latestDisclosureCount())

    @PostMapping("/api/trading/backtests/disclosure-scores")
    fun scoreDisclosures(
        @RequestBody body: DisclosureScoreRequest,
    ): DisclosureScoreView {
        guarded { disclosureScores.run(body.from, body.to) }
        return query.latestDisclosureScore() ?: notStored()
    }

    @GetMapping("/api/trading/backtests/disclosure-scores/latest")
    fun latestDisclosureScore(): ResponseEntity<String> = jsonOrNull(query.latestDisclosureScore())

    private fun jsonOrNull(value: Any?): ResponseEntity<String> =
        ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(if (value == null) "null" else json.writeValueAsString(value))

    private fun notStored(): Nothing = throw ApiStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "측정 결과를 저장하지 못했습니다")

    private fun guarded(work: () -> Unit) {
        try {
            work()
        } catch (e: BacktestRequestInvalid) {
            throw BadRequestException("측정 요청이 올바르지 않습니다: ${e.message}")
        } catch (e: DisclosureHistoryUnavailable) {
            throw ApiStatusException(HttpStatus.CONFLICT, "DART 키(DART_API_KEY)가 없어 과거 공시를 받을 수 없습니다")
        } catch (e: BacktestBusy) {
            throw ApiStatusException(HttpStatus.CONFLICT, "백테스트나 측정이 이미 돌고 있습니다")
        } catch (e: BacktestTimedOut) {
            throw ApiStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "측정이 제한 시간(${e.limit.toMinutes().coerceAtLeast(1)}분) 안에 끝나지 않았습니다. 기간을 줄이고 다시 시도하세요",
            )
        } catch (e: IllegalStateException) {
            // 메시지에 비밀값을 넣지 않는다.
            throw ApiStatusException(HttpStatus.SERVICE_UNAVAILABLE, "측정을 돌릴 수 없습니다: ${e.message}")
        }
    }
}
