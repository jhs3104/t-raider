package com.traid.trading.command.domain

import com.traid.common.ChartLevels
import com.traid.common.TrendDirection
import java.math.BigDecimal

/** 차트 거름망이 본 값. 통과한 진입 주문의 입력 스냅샷에 남긴다. 선과 ATR은 코드가 일봉에서 계산한 사실이고 AI 판단이 아니다. */
data class ChartFilterReading(
    val price: BigDecimal,
    val atr: Double,
    /** 지금 가격 위 가장 가까운 저항선. 없으면 null. */
    val resistance: Double?,
    /** (저항선 - 가격) / ATR. 저항선이 없으면 null. */
    val roomAtr: Double?,
    /** 깨지지 않은 내려오는 추세선의 마지막 봉 자리 가격. 그런 선이 없으면 null. */
    val fallingTrendline: Double?,
) {
    val belowFallingTrendline: Boolean get() = fallingTrendline != null && price.toDouble() < fallingTrendline
}

sealed interface ChartFilterResult {
    data class Passed(
        val reading: ChartFilterReading,
    ) : ChartFilterResult

    /** [reading]은 일봉이 없거나 모자라면([Rejection.CHART_UNAVAILABLE]) null이다. */
    data class Rejected(
        val reason: String,
        val reading: ChartFilterReading?,
    ) : ChartFilterResult
}

/**
 * 판정 경로의 차트 거름망 (ADR-0024 1절). 순수 함수이고 엔진 순환과 백테스트가 같은 코드를 쓴다.
 * 입력은 완결된 일봉(오래된 것부터)과 지금 가격이다. 선은 지금 가격을 기준으로 가른다: 가격 위의 선이 저항선이다([LevelPlanner]와 같다).
 * 일봉이 없거나 ATR을 낼 수 없으면 사지 않는 쪽이다(모르면 안 산다).
 */
object ChartFilter {
    /** ATR과 스윙 고점·저점을 낼 수 있는 가장 적은 봉 수. */
    const val MIN_BARS = ChartLevels.ATR_PERIOD + 2 * ChartLevels.DAILY_SWING + 1

    fun check(
        rule: ChartFilterRule,
        price: BigDecimal,
        candles: List<DailyCandle>,
    ): ChartFilterResult {
        if (candles.size < MIN_BARS) return ChartFilterResult.Rejected(Rejection.CHART_UNAVAILABLE, null)
        val result = ChartLevels.compute(candles.map { it.toBar() }, ChartLevels.DAILY_SWING)
        val atr = result.summary?.atr?.takeIf { it > 0.0 } ?: return ChartFilterResult.Rejected(Rejection.CHART_UNAVAILABLE, null)
        val now = price.toDouble()
        val resistance =
            result.levels
                .map { it.price }
                .filter { it > now }
                .minOrNull()
        val line = result.trendLines.firstOrNull { it.direction == TrendDirection.FALLING && !it.broken }
        val reading =
            ChartFilterReading(
                price = price,
                atr = atr,
                resistance = resistance,
                roomAtr = resistance?.let { (it - now) / atr },
                fallingTrendline = line?.last?.price,
            )
        if (reading.roomAtr != null && reading.roomAtr < rule.minRoomAtr.toDouble()) {
            return ChartFilterResult.Rejected(Rejection.NO_ROOM_TO_RESISTANCE, reading)
        }
        if (rule.rejectBelowFallingTrendline && reading.belowFallingTrendline) {
            return ChartFilterResult.Rejected(Rejection.BELOW_FALLING_TRENDLINE, reading)
        }
        return ChartFilterResult.Passed(reading)
    }
}
