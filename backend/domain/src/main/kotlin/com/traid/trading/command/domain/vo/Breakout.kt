package com.traid.trading.command.domain.vo

import com.traid.common.Bar
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

/** 완결된 일봉 하나. 날짜는 그 시장의 현지 거래일이다. */
data class DailyCandle(
    val date: LocalDate,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
) {
    /** 공유 커널의 계산용 봉. 시각은 날짜의 자정(UTC)으로 고정한다(날짜 순서만 쓰인다). */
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

/**
 * 돌파 신호 하나: 한 종목의 마지막 완결된 일봉([barDate])에서 낸 것. 가격만으로 정한다(AI 판단이 아니다).
 * 주문을 낼 때는 이 값이 아니라 그때의 가격으로 손절과 목표를 다시 계획하고, 계획에 쓸 선은 [levels]에서 가져온다.
 */
data class BreakoutHit(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val barDate: LocalDate,
    val kind: BreakoutKind,
    /** 넘은 저항선의 가격. 추세선이면 마지막 봉 자리까지 늘린 가격이다. */
    val levelPrice: Double,
    /** 저항선이 닿은 횟수. 추세선이면 선을 이은 고점 수(2)다. */
    val touches: Int,
    /** 신호를 낸 일봉의 종가. */
    val close: Double,
    val atr: Double,
    /** 신호 일봉의 거래량 / 최근 20봉 평균. */
    val volumeRatio: Double,
    val sma: Double,
    /** 신호 일봉까지 계산한 지지·저항선 가격(전부). 손절과 목표를 정하는 데 쓴다. */
    val levels: List<Double>,
) {
    /** 같은 신호로 다시 사지 않게 주문에 남기는 ID. */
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

/** 진입가에서 정한 손절과 목표. [supportUsed], [resistanceUsed]는 선에서 왔을 때만 값이 있다(없으면 고정 비율을 썼다). */
data class LevelPlan(
    val entry: BigDecimal,
    val stop: BigDecimal,
    val target: BigDecimal,
    val supportUsed: BigDecimal?,
    val resistanceUsed: BigDecimal?,
    /** (목표 - 진입가) / (진입가 - 손절). 목표가 저항선에서 왔을 때만 값이 있다. */
    val rewardRisk: BigDecimal?,
) {
    val riskPerShare: BigDecimal get() = entry.subtract(stop)
}
