package com.traid.agent.command.application

import com.traid.agent.command.domain.vo.ChartFacts
import com.traid.agent.command.domain.vo.LevelFacts
import com.traid.agent.command.domain.vo.TrendDirection
import com.traid.agent.command.domain.vo.TrendFacts
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.market.query.CandleView
import com.traid.market.query.DailyBarView
import com.traid.market.query.chartLevelsOf
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/**
 * 의견 입력의 `chart` (ADR-0021 5절). 완결된 일봉과 시장 컨텍스트의 자동 선(`ChartLevelsView`)에서 숫자를 계산한다.
 * 일봉이 모자라면(21개 미만) null이다. 계산값이며 AI 판단이 아니다.
 */
object ChartFactsCalculator {
    const val MIN_BARS = 21

    fun compute(
        market: Market,
        bars: List<DailyBarView>,
        now: Instant,
    ): ChartFacts? {
        val today = MarketSessions.tradingDateOf(market, now)
        val closeAt = MarketSessions.regularSession(market, today).second.toInstant()
        // 진행 중인 봉은 쓰지 않는다.
        val done = bars.sortedBy { it.date }.filter { it.date.isBefore(today) || (it.date == today && !now.isBefore(closeAt)) }
        if (done.size < MIN_BARS) return null
        val last = done.last()
        val close = last.close.toDouble()
        if (close <= 0.0) return null
        val closes = done.map { it.close.toDouble() }
        val sma20 = closes.takeLast(20).average()
        val levels =
            chartLevelsOf(
                done.map {
                    CandleView(
                        MarketSessions.regularSession(market, it.date).second.toInstant(),
                        it.open,
                        it.high,
                        it.low,
                        it.close,
                        it.volume,
                    )
                },
                "1d",
            )
        val atr = levels.summary?.atr?.takeIf { it > 0.0 }
        val support = levels.levels.filter { it.kind == "SUPPORT" && it.price < close }.maxByOrNull { it.price }
        val resistance = levels.levels.filter { it.kind == "RESISTANCE" && it.price > close }.minByOrNull { it.price }
        val trend = levels.trendLines.maxByOrNull { it.to.time }
        return ChartFacts(
            asOfBar = last.date,
            close = r(close),
            smaGapPct20 = r((close / sma20 - 1.0) * 100.0),
            return5dPct = r((close / closes[closes.size - 6] - 1.0) * 100.0),
            return20dPct = r((close / closes[closes.size - 21] - 1.0) * 100.0),
            atrPct = atr?.let { r(it / close * 100.0) },
            volumeRatio20 = levels.summary?.volumeRatio?.let(::r),
            nearestSupport = if (atr != null && support != null) LevelFacts(r((support.price - close) / atr), support.touches) else null,
            nearestResistance =
                if (atr != null &&
                    resistance != null
                ) {
                    LevelFacts(r((resistance.price - close) / atr), resistance.touches)
                } else {
                    null
                },
            trend =
                trend?.let {
                    TrendFacts(
                        if (it.direction == "RISING") TrendDirection.RISING else TrendDirection.FALLING,
                        it.broken,
                    )
                },
        )
    }

    private fun r(x: Double): Double = if (x.isFinite()) BigDecimal(x).setScale(2, RoundingMode.HALF_UP).toDouble() else 0.0
}
