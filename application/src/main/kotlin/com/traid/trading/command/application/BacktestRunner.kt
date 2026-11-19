package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.IndicatorReading
import com.traid.trading.command.domain.JudgmentInput
import com.traid.trading.command.domain.RuleSet
import com.traid.trading.command.domain.TradingLimits
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** 저장된 판정과 지표 이력(시점 기준 계약 뷰). 운영 시작 뒤 것만 있다. */
interface StoredJudgmentHistory {
    fun judgments(
        from: Instant,
        to: Instant,
    ): List<JudgmentInput>

    fun nasdaqReadings(
        from: Instant,
        to: Instant,
    ): List<IndicatorReading>
}

/** 일봉 공급. 운영에서는 토스 일봉이다(별도로 저장하지 않는다). */
fun interface BacktestBarSource {
    fun bars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar>
}

class BacktestRequestInvalid(
    message: String,
) : IllegalArgumentException(message)

/**
 * 저장된 입력으로 [Backtester]를 돌리고 결과를 저장한다. 범위는 [MAX_DAYS]일, 종목은 [MAX_SYMBOLS]개로 제한한다.
 * [priceOnly]가 켜지면 판정 조건을 보지 않고 일봉만 쓰며, 결과에 그 사실을 남긴다.
 */
class BacktestRunner(
    private val rules: RuleSet,
    private val limits: TradingLimits,
    private val watchlist: WatchlistSource,
    private val bars: BacktestBarSource,
    private val history: StoredJudgmentHistory,
    private val store: BacktestResultStore,
    private val usdKrw: () -> BigDecimal,
    private val clock: Clock,
) {
    fun run(
        from: LocalDate,
        to: LocalDate,
        priceOnly: Boolean,
    ): BacktestRecord {
        if (to.isBefore(from)) throw BacktestRequestInvalid("to must not be before from")
        if (Duration.between(from.atStartOfDay(), to.atStartOfDay()).toDays() > MAX_DAYS) {
            throw BacktestRequestInvalid("range is limited to $MAX_DAYS days")
        }
        val listed = watchlist.watchlist()
        if (listed.isEmpty()) throw BacktestRequestInvalid("watchlist is empty")
        if (listed.size > MAX_SYMBOLS) throw BacktestRequestInvalid("watchlist is limited to $MAX_SYMBOLS symbols for a backtest")

        val effective = if (priceOnly) rules.copy(priceOnly = true) else rules
        val warmupFrom = from.minusDays(WARMUP_DAYS)
        val series =
            listed.mapNotNull { inst ->
                val list = bars.bars(inst.symbol, inst.market, warmupFrom, to)
                if (list.isEmpty()) null else BacktestSeries(inst.symbol, inst.market, list)
            }
        val windowStart = from.minusDays(1).atTime(LocalTime.MIN).toInstant(ZoneOffset.UTC)
        val windowEnd = to.plusDays(1).atTime(LocalTime.MAX).toInstant(ZoneOffset.UTC)
        val judgments = if (priceOnly) emptyList() else history.judgments(windowStart, windowEnd)
        val nasdaq = if (priceOnly) emptyList() else history.nasdaqReadings(windowStart.minus(Duration.ofDays(2)), windowEnd)
        val result =
            Backtester().run(
                BacktestInput(
                    rules = effective,
                    limits = limits,
                    series = series,
                    judgments = judgments,
                    nasdaqReadings = nasdaq,
                    watchlist = listed.map { it.symbol }.toSet(),
                    usdKrw = runCatching { usdKrw() }.getOrDefault(BigDecimal("1400")),
                    from = from,
                    to = to,
                ),
            )
        val record = BacktestRecord(clock.instant(), effective.version, from, to, result, priceOnly)
        store.save(record)
        return record
    }

    companion object {
        const val MAX_DAYS = 120L
        const val MAX_SYMBOLS = 30
        const val WARMUP_DAYS = 45L
    }
}
