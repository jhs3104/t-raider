package com.traid.trading.command.domain.vo

import com.traid.common.Bar
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

data class DailyCandle(
    val date: LocalDate,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
) {
    fun toBar(): Bar =
        Bar(
            date.atStartOfDay().toInstant(ZoneOffset.UTC),
            open.toDouble(),
            high.toDouble(),
            low.toDouble(),
            close.toDouble(),
            volume.toDouble(),
        )
}

enum class BreakoutKind { RESISTANCE, TRENDLINE }

/** 가격만으로 낸 신호다(AI 판단이 아니다). 주문할 때는 그때의 가격으로 손절과 목표를 다시 계획한다. */
data class BreakoutHit(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val barDate: LocalDate,
    val kind: BreakoutKind,
    val levelPrice: Double,
    val touches: Int,
    val close: Double,
    val atr: Double,
    val volumeRatio: Double,
    val sma: Double,
    val levels: List<Double>,
) {
    val id: String get() = "breakout:${symbol.value}:$barDate"
}

sealed interface BreakoutResult {
    data class Hit(
        val hit: BreakoutHit,
    ) : BreakoutResult

    data class Rejected(
        val reason: String,
    ) : BreakoutResult
}

data class LevelPlan(
    val entry: BigDecimal,
    val stop: BigDecimal,
    val target: BigDecimal,
    val supportUsed: BigDecimal?,
    val resistanceUsed: BigDecimal?,
    val rewardRisk: BigDecimal?,
) {
    val riskPerShare: BigDecimal get() = entry.subtract(stop)
}
