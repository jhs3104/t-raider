package com.traid.trading.command.application

import java.time.Duration
import java.time.LocalDate

/** 공시 신호 채점(ADR-0034 2단계). 백테스트·측정과 같은 실행기를 써서 한 번에 하나만 돈다. 기간을 비우면 오늘까지 3년이다. DART를 부르지 않는다. */
class ScoreDisclosureSignalsUseCase(
    private val runner: () -> DisclosureScoringRunner,
    private val timeout: Duration = DEFAULT_TIMEOUT,
    private val executor: BacktestExecutor = BacktestExecutor(),
) {
    fun run(
        from: LocalDate?,
        to: LocalDate?,
    ): DisclosureScoreRecord = executor.run(timeout) { runner().run(from, to) }

    companion object {
        val DEFAULT_TIMEOUT: Duration = MeasurementRange.DEFAULT_TIMEOUT
    }
}
