package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.RollingBacktestSummary
import com.traid.trading.command.domain.vo.RollingWindow
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/** 같은 창들을 시장 추세 관문을 끄고([marketTrendGate] false) 또는 켜고 돌린 결과(ADR-0033 2절). */
data class RollingRun(
    val marketTrendGate: Boolean,
    val summary: RollingBacktestSummary,
    val windows: List<RollingWindow>,
)

/** [indexBars]는 시장마다 받은 완결 지수 일봉 수, [indexErrors]는 받지 못한 시장의 예외 종류다. 관문을 켠 실행이 없으면 둘 다 비어 있다. */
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
    val runs: List<RollingRun>,
    val indexBars: Map<Market, Int> = emptyMap(),
    val indexErrors: Map<Market, String> = emptyMap(),
)

interface RollingBacktestStore {
    fun save(record: RollingBacktestRecord)

    fun latest(): RollingBacktestRecord?
}

/**
 * 시작일을 옮기는 백테스트(ADR-0033 1절, 설계 5.2). 가격만 쓴 백테스트를 [WINDOW_DAYS]일 창으로 [STEP_TRADING_DAYS]거래일씩
 * 옮겨 가며 엔진과 같은 코드([Backtester], 한도 포함)로 돌린다. 일봉과 지수 일봉은 한 번 받아 모든 창이 같이 쓴다.
 * 창 하나는 같은 기간의 일반 백테스트와 같은 실행이다(같은 대상, 같은 웜업).
 * 시장 추세 관문은 [run]의 marketTrendGate가 null이면 끈 것과 켠 것을 둘 다 돌리고, 값을 주면 그쪽만 돌린다.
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
        marketTrendGate: Boolean? = null,
    ): RollingBacktestRecord {
        val (start, end) = MeasurementRange.resolve(from, to, clock)
        val gates = marketTrendGate?.let { listOf(it) } ?: listOf(false, true)
        val prepared =
            gates.associateWith { gate ->
                backtests.prepare(
                    start,
                    end,
                    priceOnly = true,
                    entryPaths = entryPaths,
                    exitPolicy = exitPolicy,
                    chartFilter = chartFilter,
                    maxDays = MeasurementRange.MAX_DAYS,
                    marketTrendGate = gate,
                )
            }
        if (start.plusDays(WINDOW_DAYS - 1L).isAfter(end)) {
            throw BacktestRequestInvalid("a rolling backtest needs at least $WINDOW_DAYS days")
        }
        val first = prepared.getValue(gates.first())
        val series = MeasurementRange.completedOnly(backtests.fetch(first, start.minusDays(first.warmupDays), end), clock)
        val fetched =
            if (true in gates) {
                // 지수 60일 이동평균을 첫 창부터 낼 수 있게 종목 일봉의 웜업과 상관없이 넉넉히 받는다.
                val indexFrom = start.minusDays(maxOf(first.warmupDays, BacktestRunner.LEVEL_WARMUP_DAYS))
                backtests.fetchIndexes(first, indexFrom, end)
            } else {
                IndexFetch(emptyMap(), emptyMap())
            }
        val indexes = MeasurementRange.completedIndexes(fetched.bars, clock)
        val tradingDays =
            series
                .flatMap { s -> s.bars.map { it.date } }
                .filter { !it.isBefore(start) && !it.isAfter(end) }
                .distinct()
                .sorted()
        val starts = tradingDays.filterIndexed { i, _ -> i % STEP_TRADING_DAYS == 0 }.filter { !it.plusDays(WINDOW_DAYS - 1L).isAfter(end) }
        if (starts.isEmpty()) throw BacktestRequestInvalid("no window fits the daily bars between $start and $end")
        val runs =
            gates.map { gate ->
                val p = prepared.getValue(gate)
                val windows =
                    starts.map { windowFrom ->
                        MeasurementRange.checkInterrupted()
                        val windowTo = windowFrom.plusDays(WINDOW_DAYS - 1L)
                        val firstDay = windowFrom.minusDays(p.warmupDays)
                        val slice =
                            series
                                .map { s -> s.copy(bars = s.bars.filter { !it.date.isBefore(firstDay) && !it.date.isAfter(windowTo) }) }
                                .filter { it.bars.isNotEmpty() }
                        val r = backtests.backtest(p, slice, windowFrom, windowTo, if (gate) indexes else emptyMap())
                        RollingWindow(windowFrom, windowTo, r.tradeCount, r.netPnlKrw, r.maxDrawdownKrw, r.winRate)
                    }
                RollingRun(gate, RollingBacktestSummary.of(windows, p.limits.dailyLossKrw), windows)
            }
        val rules = first.rules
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
                runs = runs,
                indexBars = indexes.mapValues { it.value.size }.toSortedMap(),
                indexErrors = fetched.errors,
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
