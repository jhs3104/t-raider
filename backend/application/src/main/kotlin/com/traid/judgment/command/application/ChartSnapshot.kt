package com.traid.judgment.command.application

import com.traid.account.query.ChartDrawingView
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.market.query.CandleView
import com.traid.market.query.ChartLevelsView
import java.time.Instant
import java.time.LocalDate
import kotlin.math.round

/** 뉴스 없이 숫자 사실만 담는다. */
object ChartSnapshot {
    const val RECENT_CLOSES = 20

    fun build(
        symbol: Symbol,
        market: Market,
        candles: List<CandleView>,
        levels: ChartLevelsView,
        drawings: List<ChartDrawingView>,
    ): Map<String, Any?> {
        val zone = market.zone()

        fun date(t: Instant): LocalDate = t.atZone(zone).toLocalDate()

        val closes = candles.map { it.close.toDouble() }
        val recent =
            closes
                .takeLast(RECENT_CLOSES + 1)
                .zipWithNext { a, b -> if (a == 0.0) null else r2((b / a - 1) * 100) }
        val last = candles.last()
        val lastMs = last.time.toEpochMilli()
        return linkedMapOf(
            "symbol" to symbol.value,
            "market" to market.name,
            "interval" to "1d",
            "as_of_bar" to date(last.time).toString(),
            "bars_used" to candles.size,
            "last_close" to r2(last.close.toDouble()),
            "recent_close_changes_pct" to recent,
            "support_resistance" to
                levels.levels.map {
                    mapOf(
                        "kind" to it.kind.lowercase(),
                        "price" to r2(it.price),
                        "touches" to it.touches,
                        "last_touch" to date(it.lastTouch).toString(),
                    )
                },
            "trend_lines" to
                levels.trendLines.map {
                    mapOf(
                        "direction" to it.direction.lowercase(),
                        "from" to mapOf("date" to date(it.from.time).toString(), "price" to r2(it.from.price)),
                        "to" to mapOf("date" to date(it.to.time).toString(), "price" to r2(it.to.price)),
                        "price_at_last_bar" to r2(it.last.price),
                        "slope_per_bar" to r2(it.slope),
                        "broken" to it.broken,
                    )
                },
            "summary" to
                levels.summary?.let {
                    mapOf(
                        "support_distance_pct" to it.supportDistancePct?.let(::r2),
                        "resistance_distance_pct" to it.resistanceDistancePct?.let(::r2),
                        "atr14" to it.atr?.let(::r2),
                        "volume_vs_20bar_avg" to it.volumeRatio?.let(::r2),
                    )
                },
            "user_drawings" to drawings.mapNotNull { describe(it, lastMs, ::date) },
        )
    }

    private fun describe(
        d: ChartDrawingView,
        lastMs: Long,
        date: (Instant) -> LocalDate,
    ): Map<String, Any?>? =
        when (d.kind) {
            "HORIZONTAL" -> d.price?.let { mapOf("type" to "horizontal_level", "price" to r2(it)) }
            "TREND" -> {
                val a = d.from
                val b = d.to
                if (a == null || b == null || a.time == b.time) {
                    null
                } else {
                    val slopePerMs = (b.price - a.price) / (b.time.toEpochMilli() - a.time.toEpochMilli())
                    mapOf(
                        "type" to "trend_line",
                        "from" to mapOf("date" to date(a.time).toString(), "price" to r2(a.price)),
                        "to" to mapOf("date" to date(b.time).toString(), "price" to r2(b.price)),
                        "price_at_last_bar" to r2(b.price + slopePerMs * (lastMs - b.time.toEpochMilli())),
                    )
                }
            }
            else -> null
        }

    private fun r2(x: Double): Double = round(x * 100) / 100
}
