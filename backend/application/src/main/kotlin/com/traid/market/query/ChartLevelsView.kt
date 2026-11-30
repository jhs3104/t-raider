package com.traid.market.query

import com.traid.common.Bar
import com.traid.common.ChartLevels
import java.time.Instant

data class ChartPointView(
    val time: Instant,
    val price: Double,
)

data class PriceLevelView(
    val kind: String,
    val price: Double,
    val touches: Int,
    val firstTouch: Instant,
    val lastTouch: Instant,
)

data class TrendLineView(
    val direction: String,
    val from: ChartPointView,
    val to: ChartPointView,
    val last: ChartPointView,
    val slope: Double,
    val broken: Boolean,
)

data class LevelSummaryView(
    val lastClose: Double,
    val supportDistancePct: Double?,
    val resistanceDistancePct: Double?,
    val atr: Double?,
    val volumeRatio: Double?,
)

/** AI 판단이 아닌 계산값이다. */
data class ChartLevelsView(
    val levels: List<PriceLevelView>,
    val trendLines: List<TrendLineView>,
    val summary: LevelSummaryView?,
)

fun chartLevelsOf(
    candles: List<CandleView>,
    interval: String,
): ChartLevelsView {
    val bars =
        candles.map {
            Bar(it.time, it.open.toDouble(), it.high.toDouble(), it.low.toDouble(), it.close.toDouble(), it.volume.toDouble())
        }
    val r = ChartLevels.compute(bars, if (interval == "1m") ChartLevels.MINUTE_SWING else ChartLevels.DAILY_SWING)

    fun com.traid.common.ChartPoint.view() = ChartPointView(time, price)
    return ChartLevelsView(
        r.levels.map { PriceLevelView(it.kind.name, it.price, it.touches, it.firstTouch, it.lastTouch) },
        r.trendLines.map { TrendLineView(it.direction.name, it.from.view(), it.to.view(), it.last.view(), it.slope, it.broken) },
        r.summary?.let { LevelSummaryView(it.lastClose, it.supportDistancePct, it.resistanceDistancePct, it.atr, it.volumeRatio) },
    )
}
