package com.traid.trading.command.domain.service

import com.traid.common.ChartLevels
import com.traid.common.TrendDirection
import com.traid.trading.command.domain.vo.ChartFilterReading
import com.traid.trading.command.domain.vo.ChartFilterResult
import com.traid.trading.command.domain.vo.ChartFilterRule
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.Rejection
import java.math.BigDecimal

/**
 * 판정 경로의 차트 거름망 (ADR-0024 1절). 순수 함수이고 엔진 순환과 백테스트가 같은 코드를 쓴다.
 * 입력은 완결된 일봉(오래된 것부터)과 지금 가격이다. 선은 지금 가격을 기준으로 가른다: 가격 위의 선이 저항선이다([LevelPlannerService]와 같다).
 * 일봉이 없거나 ATR을 낼 수 없으면 사지 않는 쪽이다(모르면 안 산다).
 */
object ChartFilterService {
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
