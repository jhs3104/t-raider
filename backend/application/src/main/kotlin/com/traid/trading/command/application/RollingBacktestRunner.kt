package com.traid.trading.command.application

import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.RollingBacktestSummary
import com.traid.trading.command.domain.vo.RollingWindow
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

data class RollingBacktestRecord(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate,
    val to: LocalDate,
    val entryPaths: List<String>,
    val exitByPath: Map<String, ExitPolicy>,
    val chartFilter: Boolean,
    val windowDays: Int,
    val stepTradingDays: Int,
    val summary: RollingBacktestSummary,
    val windows: List<RollingWindow>,
)

interface RollingBacktestStore {
    fun save(record: RollingBacktestRecord)

    fun latest(): RollingBacktestRecord?
}

/**
 * 시작일을 옮기는 백테스트(ADR-0033 1절, 설계 5.2). 가격만 쓴 백테스트를 [WINDOW_DAYS]일 창으로 [STEP_TRADING_DAYS]거래일씩
 * 옮겨 가며 엔진과 같은 코드([Backtester], 한도 포함)로 돌린다. 일봉은 종목마다 한 번 받아 모든 창이 같이 쓴다.
 * 창 하나는 같은 기간의 일반 백테스트와 같은 실행이다(같은 대상, 같은 웜업).
 */
class RollingBacktestRunner(
    private val backtests: BacktestRunner,
    private val store: RollingBacktestStore,
    private val clock: Clock,
) {
    fun run(
        from: LocalDate? = null,
        to: LocalDate? = null,
        entryPaths: List<String>? = null,
        exitPolicy: String? = null,
        chartFilter: Boolean? = null,
    ): RollingBacktestRecord {
        val (start, end) = MeasurementRange.resolve(from, to, clock)
        val prepared =
            backtests.prepare(
                start,
                end,
                priceOnly = true,
                entryPaths = entryPaths,
                exitPolicy = exitPolicy,
                chartFilter = chartFilter,
                maxDays = MeasurementRange.MAX_DAYS,
            )
        if (start.plusDays(WINDOW_DAYS - 1L).isAfter(end)) {
            throw BacktestRequestInvalid("a rolling backtest needs at least $WINDOW_DAYS days")
        }
        val series = MeasurementRange.completedOnly(backtests.fetch(prepared, start.minusDays(prepared.warmupDays), end), clock)
        val tradingDays =
            series
                .flatMap { s -> s.bars.map { it.date } }
                .filter { !it.isBefore(start) && !it.isAfter(end) }
                .distinct()
                .sorted()
        val starts = tradingDays.filterIndexed { i, _ -> i % STEP_TRADING_DAYS == 0 }.filter { !it.plusDays(WINDOW_DAYS - 1L).isAfter(end) }
        if (starts.isEmpty()) throw BacktestRequestInvalid("no window fits the daily bars between $start and $end")
        val windows =
            starts.map { windowFrom ->
                MeasurementRange.checkInterrupted()
                val windowTo = windowFrom.plusDays(WINDOW_DAYS - 1L)
                val first = windowFrom.minusDays(prepared.warmupDays)
                val slice =
                    series
                        .map { s -> s.copy(bars = s.bars.filter { !it.date.isBefore(first) && !it.date.isAfter(windowTo) }) }
                        .filter { it.bars.isNotEmpty() }
                val r = backtests.backtest(prepared, slice, windowFrom, windowTo)
                RollingWindow(windowFrom, windowTo, r.tradeCount, r.netPnlKrw, r.maxDrawdownKrw, r.winRate)
            }
        val rules = prepared.rules
        val record =
            RollingBacktestRecord(
                ranAt = clock.instant(),
                ruleSetVersion = rules.version,
                from = start,
                to = end,
                entryPaths = backtests.enabledPaths(rules),
                exitByPath = backtests.exitPolicyByPath(rules),
                chartFilter = backtests.chartFilterOn(rules),
                windowDays = WINDOW_DAYS,
                stepTradingDays = STEP_TRADING_DAYS,
                summary = RollingBacktestSummary.of(windows, prepared.limits.dailyLossKrw),
                windows = windows,
            )
        store.save(record)
        return record
    }

    companion object {
        /** ADR-0033: 일반 백테스트의 기간(120일)과 같은 창을 5거래일씩 옮긴다. */
        const val WINDOW_DAYS = 120
        const val STEP_TRADING_DAYS = 5
    }
}
