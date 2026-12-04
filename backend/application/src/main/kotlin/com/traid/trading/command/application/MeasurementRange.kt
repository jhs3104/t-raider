package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.zone
import java.time.Clock
import java.time.Duration
import java.time.LocalDate

/** 신호 채점과 시작일을 옮기는 백테스트(ADR-0033), 공시 종류별 건수 세기(ADR-0034)가 같이 쓰는 기간 규칙. 일반 백테스트의 상한(BacktestRunner.MAX_DAYS)과 따로 둔다. */
internal object MeasurementRange {
    const val DEFAULT_YEARS = 2L

    /** 웜업(150일)을 더한 3년은 거래일 약 860개라 토스 일봉 이어 받기 상한(TossBacktestBars.MAX_PAGES x 200개) 안에 든다. 모자라면 일봉 받기가 실패한다. */
    const val MAX_DAYS = 3L * 366

    fun resolve(
        from: LocalDate?,
        to: LocalDate?,
        clock: Clock,
        defaultYears: Long = DEFAULT_YEARS,
    ): Pair<LocalDate, LocalDate> {
        val end = to ?: LocalDate.now(clock.withZone(Market.KR.zone()))
        return (from ?: end.minusYears(defaultYears)) to end
    }

    /** 그 시장의 오늘 봉은 아직 진행 중일 수 있으므로 쓰지 않는다. */
    fun completedOnly(
        series: List<BacktestSeries>,
        clock: Clock,
    ): List<BacktestSeries> =
        series
            .map { s ->
                val today = MarketSessions.tradingDateOf(s.market, clock.instant())
                s.copy(bars = s.bars.filter { it.date.isBefore(today) }.sortedBy { it.date })
            }.filter { it.bars.isNotEmpty() }

    /** 지수 일봉도 같은 기준이다. 시장 추세 관문은 완결된 지수 봉만 본다. */
    fun completedIndexes(
        indexes: Map<Market, List<DailyBar>>,
        clock: Clock,
    ): Map<Market, List<DailyBar>> =
        indexes.mapValues { (market, bars) ->
            val today = MarketSessions.tradingDateOf(market, clock.instant())
            bars.filter { it.date.isBefore(today) }.sortedBy { it.date }
        }

    fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("measurement cancelled")
    }

    /** 일봉을 받는 데만 200종목 x 3~4번 호출이 들고, 창을 수십 번 돌리므로 일반 백테스트(5분)와 따로 둔다. */
    val DEFAULT_TIMEOUT: Duration = Duration.ofMinutes(30)
}
