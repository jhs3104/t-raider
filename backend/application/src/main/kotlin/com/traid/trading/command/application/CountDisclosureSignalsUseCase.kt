package com.traid.trading.command.application

import java.time.Duration
import java.time.LocalDate

/** 공시 종류별 건수 세기(ADR-0034 1단계). 백테스트·측정과 같은 실행기를 써서 한 번에 하나만 돈다. 기간을 비우면 오늘까지 3년이다. */
class CountDisclosureSignalsUseCase(
    private val runner: () -> DisclosureCountRunner,
    private val timeout: Duration = DEFAULT_TIMEOUT,
    private val executor: BacktestExecutor = BacktestExecutor(),
) {
    fun run(
        from: LocalDate?,
        to: LocalDate?,
    ): DisclosureCountRecord = executor.run(timeout) { runner().run(from, to) }

    companion object {
        /** 시장 전체 3년은 DART 호출이 1만 번 안팎이다. 초당 4번이면 호출 시간만 45분을 넘는다. */
        val DEFAULT_TIMEOUT: Duration = Duration.ofHours(3)
    }
}
