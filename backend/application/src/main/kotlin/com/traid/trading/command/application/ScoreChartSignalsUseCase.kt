package com.traid.trading.command.application

import java.time.Duration
import java.time.LocalDate

/** 신호 채점(ADR-0033). 백테스트와 같은 실행기를 써서 한 번에 하나만 돈다. 기간을 비우면 오늘까지 2년이다. */
class ScoreChartSignalsUseCase(
    private val runner: () -> SignalScoringRunner,
    private val timeout: Duration = DEFAULT_TIMEOUT,
    private val executor: BacktestExecutor = BacktestExecutor(),
) {
    fun run(
        from: LocalDate?,
        to: LocalDate?,
    ): SignalScoreRecord = executor.run(timeout) { runner().run(from, to) }

    companion object {
        val DEFAULT_TIMEOUT: Duration = MeasurementRange.DEFAULT_TIMEOUT
    }
}
