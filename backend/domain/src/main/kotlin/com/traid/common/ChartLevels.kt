package com.traid.common

import java.time.Instant
import kotlin.math.abs
import kotlin.math.max

/**
 * 계산용 봉. 가격은 Double이다. 이 계산의 결과는 매매 컨텍스트가 손절·목표·진입 신호를 정하는 데도 쓰이므로
 * 주문에 닿는다: 호출하는 쪽이 값을 BigDecimal로 바꾸고 호가 단위(시장별 가격 칸)에 맞춰 반올림해서 쓴다.
 */
data class Bar(
    val time: Instant,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
)

enum class SwingKind { HIGH, LOW }

/** 고점·저점. index는 봉 목록에서의 자리다. */
data class Pivot(
    val index: Int,
    val time: Instant,
    val price: Double,
    val kind: SwingKind,
)

enum class LevelKind { SUPPORT, RESISTANCE }

data class PriceLevel(
    val price: Double,
    val touches: Int,
    val firstTouch: Instant,
    val lastTouch: Instant,
    val kind: LevelKind,
)

data class ChartPoint(
    val time: Instant,
    val price: Double,
)

enum class TrendDirection { RISING, FALLING }

/** 두 저점(고점)을 잇는 선. slope는 봉 하나당 가격 변화, last는 마지막 봉 자리까지 늘린 끝점이다. */
data class TrendLine(
    val direction: TrendDirection,
    val from: ChartPoint,
    val to: ChartPoint,
    val last: ChartPoint,
    val slope: Double,
    val broken: Boolean,
)

data class LevelSummary(
    val lastClose: Double,
    val supportDistancePct: Double?,
    val resistanceDistancePct: Double?,
    val atr: Double?,
    val volumeRatio: Double?,
)

data class ChartLevelsResult(
    val levels: List<PriceLevel>,
    val trendLines: List<TrendLine>,
    val summary: LevelSummary?,
)

/**
 * 봉에서 계산한 차트 선. 모두 고점·저점에서 나온 계산값이고 AI 판단이 아니다.
 * 봉은 오래된 것부터 들어온다.
 */
object ChartLevels {
    const val DAILY_SWING = 3
    const val MINUTE_SWING = 5
    const val ATR_PERIOD = 14
    const val VOLUME_PERIOD = 20
    const val TOP_PER_SIDE = 3
    const val FALLBACK_TOLERANCE = 0.01
    const val ATR_TOLERANCE = 0.6
    private const val TREND_LOOKBACK_PIVOTS = 3
    private const val MAX_VIOLATION_RATE = 0.1

    fun compute(
        bars: List<Bar>,
        n: Int,
    ): ChartLevelsResult {
        if (bars.isEmpty()) return ChartLevelsResult(emptyList(), emptyList(), null)
        val last = bars.last().close
        val atr = atr(bars)
        val tolerance = tolerance(bars, atr)
        val pivots = pivots(bars, n)
        val levels = levels(bars, pivots, tolerance)
        val lines = listOfNotNull(trendLine(bars, pivots, SwingKind.LOW, tolerance), trendLine(bars, pivots, SwingKind.HIGH, tolerance))
        val support = levels.filter { it.kind == LevelKind.SUPPORT }.maxOfOrNull { it.price }
        val resistance = levels.filter { it.kind == LevelKind.RESISTANCE }.minOfOrNull { it.price }
        val volWindow = bars.takeLast(VOLUME_PERIOD)
        val avgVol = volWindow.map { it.volume }.average()
        val summary =
            LevelSummary(
                lastClose = last,
                supportDistancePct = support?.let { (last - it) / last * 100 },
                resistanceDistancePct = resistance?.let { (it - last) / last * 100 },
                atr = atr,
                volumeRatio = if (volWindow.size >= 2 && avgVol > 0) bars.last().volume / avgVol else null,
            )
        return ChartLevelsResult(levels, lines, summary)
    }

    /** 좌우 n개 봉보다 높은(낮은) 봉. 왼쪽은 엄격하게, 오른쪽은 같은 값까지 허용해 평평한 꼭대기가 두 번 잡히지 않게 한다. */
    fun pivots(
        bars: List<Bar>,
        n: Int,
    ): List<Pivot> {
        val out = mutableListOf<Pivot>()
        for (i in n until bars.size - n) {
            val left = (i - n until i)
            val right = (i + 1..i + n)
            if (left.all { bars[i].high > bars[it].high } && right.all { bars[i].high >= bars[it].high }) {
                out += Pivot(i, bars[i].time, bars[i].high, SwingKind.HIGH)
            }
            if (left.all { bars[i].low < bars[it].low } && right.all { bars[i].low <= bars[it].low }) {
                out += Pivot(i, bars[i].time, bars[i].low, SwingKind.LOW)
            }
        }
        return out
    }

    /** 단순 평균 ATR. 봉이 period+1개보다 적으면 null. */
    fun atr(
        bars: List<Bar>,
        period: Int = ATR_PERIOD,
    ): Double? {
        if (bars.size < period + 1) return null
        val tr =
            (1 until bars.size).map {
                val b = bars[it]
                val prev = bars[it - 1].close
                max(b.high - b.low, max(abs(b.high - prev), abs(b.low - prev)))
            }
        return tr.takeLast(period).average()
    }

    fun tolerance(
        bars: List<Bar>,
        atr: Double? = atr(bars),
    ): Double = if (atr != null && atr > 0) ATR_TOLERANCE * atr else bars.last().close * FALLBACK_TOLERANCE

    /** 가까운 고점·저점 가격을 묶는다. 닿은 횟수와 최근성으로 순위를 매겨 현재가 위·아래 각각 상위 3개. */
    fun levels(
        bars: List<Bar>,
        pivots: List<Pivot>,
        tolerance: Double,
    ): List<PriceLevel> {
        if (pivots.isEmpty()) return emptyList()
        val last = bars.last().close
        val clusters = mutableListOf<MutableList<Pivot>>()
        for (p in pivots.sortedBy { it.price }) {
            val current = clusters.lastOrNull()
            if (current != null && p.price - current.map { it.price }.average() <= tolerance) current += p else clusters += mutableListOf(p)
        }
        val ranked =
            clusters
                .map { c ->
                    val price = c.map { it.price }.average()
                    val sorted = c.sortedBy { it.index }
                    val level =
                        PriceLevel(
                            price,
                            c.size,
                            sorted.first().time,
                            sorted.last().time,
                            if (price <
                                last
                            ) {
                                LevelKind.SUPPORT
                            } else {
                                LevelKind.RESISTANCE
                            },
                        )
                    level to (c.size + sorted.last().index.toDouble() / bars.size)
                }.sortedByDescending { it.second }
        return LevelKind.entries.flatMap { kind -> ranked.filter { it.first.kind == kind }.take(TOP_PER_SIDE).map { it.first } }
    }

    /**
     * 최근 저점(고점) 둘을 잇는다. 저점은 올라가는 쪽, 고점은 내려가는 쪽만 본다.
     * 뒤따르는 봉의 종가가 선을 tolerance 넘게 벗어난 비율이 10%를 넘으면 버린다(마지막 봉은 이탈 판정에만 쓴다).
     */
    fun trendLine(
        bars: List<Bar>,
        pivots: List<Pivot>,
        kind: SwingKind,
        tolerance: Double,
    ): TrendLine? {
        val same = pivots.filter { it.kind == kind }
        if (same.size < 2) return null
        val rising = kind == SwingKind.LOW
        val b = same.last()
        for (a in same.dropLast(1).takeLast(TREND_LOOKBACK_PIVOTS).reversed()) {
            if (rising != (b.price > a.price)) continue
            val slope = (b.price - a.price) / (b.index - a.index)

            fun at(i: Int) = b.price + slope * (i - b.index)

            fun beyond(i: Int) = if (rising) at(i) - bars[i].close > tolerance else bars[i].close - at(i) > tolerance
            val lastIndex = bars.lastIndex
            val checked = (a.index + 1 until lastIndex)
            if (checked.count { beyond(it) } > checked.count() * MAX_VIOLATION_RATE) continue
            return TrendLine(
                if (rising) TrendDirection.RISING else TrendDirection.FALLING,
                ChartPoint(a.time, a.price),
                ChartPoint(b.time, b.price),
                ChartPoint(bars[lastIndex].time, at(lastIndex)),
                slope,
                broken = beyond(lastIndex),
            )
        }
        return null
    }
}
