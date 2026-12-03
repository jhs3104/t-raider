package com.traid.trading.query

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 신호 채점과 시작일을 옮기는 백테스트(ADR-0033)의 마지막 결과. 가격만 쓴 측정이며 AI 판단이 아니다. */
interface MeasurementQuery {
    fun latestSignalScore(): SignalScoreView?

    fun latestRollingBacktest(): RollingBacktestView?
}

data class SignalScoreView(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate,
    val to: LocalDate,
    val targets: Int,
    /** 종류마다 시장 추세 관문을 끈 것([SignalKindScoreView.marketTrendGate] false)과 켠 것이 차례로 있다. */
    val kinds: List<SignalKindScoreView>,
    /** 시장(KR, US)마다 받은 완결 지수 일봉 수. 0이면 그 시장은 관문을 켠 쪽에서 모두 막힌다. */
    val indexBars: Map<String, Int>,
    /** 지수 일봉을 받지 못한 시장과 그 예외 종류. 비어 있으면 모두 받았다. */
    val indexErrors: Map<String, String>,
    val note: String,
)

/** 수익률은 퍼센트다. 초과수익은 지수가 아니라 같은 시장 채점 대상 종목 균등 평균 대비다. 평균과 신뢰구간은 날짜별 평균으로 낸다. */
data class SignalKindScoreView(
    val kind: String,
    val ruleId: String,
    val marketTrendGate: Boolean,
    val signals: Int,
    val days: Int,
    val meanExcessOverMembersPct: BigDecimal?,
    val ci95LowerPct: BigDecimal?,
    val ci95UpperPct: BigDecimal?,
    val firstHalfMeanPct: BigDecimal?,
    val secondHalfMeanPct: BigDecimal?,
    val minSignals: Int,
    val passed: Boolean,
    val detected: Int,
    /** 같은 종목의 앞 채점용 거래가 청산되기 전(청산일 포함)에 나서 채점하지 않은 신호. */
    val overlapping: Int,
    val notEntered: Map<String, Int>,
    val notEnteredTotal: Int,
    /** 관문을 켠 쪽에서만 있다. 신호 봉 날짜에 지수가 60일 이동평균 위가 아니었거나(market_trend_down) 지수 봉이 없어(market_trend_unknown) 사지 않은 신호. */
    val trendGateBlocked: Map<String, Int>,
    val trendGateBlockedTotal: Int,
    val unfinished: Int,
    /** 청산했지만 같은 시장 채점 대상 종목의 평균 수익률을 낼 수 없어 채점하지 않은 신호. */
    val unscored: Int,
    val exitRules: Map<String, Int>,
    /** 최근 것부터 종류마다 최대 500건이다. 더 있으면 [scoredTruncated]가 true다. 통계([signals] 등)는 모두로 낸다. */
    val scored: List<ScoredSignalView>,
    val scoredTruncated: Boolean,
)

data class ScoredSignalView(
    val symbol: String,
    val market: Market,
    val barDate: LocalDate,
    val entryDate: LocalDate,
    val entryPrice: BigDecimal,
    val stopPrice: BigDecimal,
    val targetPrice: BigDecimal,
    val exitDate: LocalDate,
    val exitPoint: String,
    val exitPrice: BigDecimal,
    val exitRuleId: String,
    val heldTradingDays: Int,
    val netReturnPct: BigDecimal,
    val membersReturnPct: BigDecimal,
    val excessOverMembersPct: BigDecimal,
)

data class RollingBacktestView(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate,
    val to: LocalDate,
    val entryPaths: List<String>,
    val exitByPath: Map<String, String>,
    val chartFilter: Boolean,
    val windowDays: Int,
    val stepTradingDays: Int,
    /** 시장 추세 관문을 끈 실행과 켠 실행. 요청에서 하나만 골랐으면 하나다. */
    val runs: List<RollingRunView>,
    val indexBars: Map<String, Int>,
    val indexErrors: Map<String, String>,
    val note: String,
)

data class RollingRunView(
    val marketTrendGate: Boolean,
    val windowCount: Int,
    val positiveWindows: Int,
    val medianNetPnlKrw: BigDecimal?,
    val medianMaxDrawdownKrw: BigDecimal?,
    val drawdownLimitKrw: BigDecimal,
    val medianPositive: Boolean,
    val mostlyPositive: Boolean,
    val drawdownWithinLimit: Boolean,
    val passed: Boolean,
    val windows: List<RollingWindowView>,
)

data class RollingWindowView(
    val from: LocalDate,
    val to: LocalDate,
    val tradeCount: Int,
    val netPnlKrw: BigDecimal,
    val maxDrawdownKrw: BigDecimal,
    val winRate: BigDecimal?,
)
