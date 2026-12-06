package com.traid.trading.query

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 신호 채점과 시작일을 옮기는 백테스트(ADR-0033), 공시 종류별 건수 세기와 공시 신호 채점(ADR-0034)의 마지막 결과. AI 판단이 아니다. */
interface MeasurementQuery {
    fun latestSignalScore(): SignalScoreView?

    fun latestRollingBacktest(): RollingBacktestView?

    fun latestDisclosureCount(): DisclosureCountView?

    fun latestDisclosureScore(): DisclosureScoreView?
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

/**
 * 공시 종류별 건수(ADR-0034 1단계). 건수만 셌고 가격·수익률은 보지 않았다.
 * [complete]가 false면 [failures]의 기간에서 멈췄고 그 뒤 기간은 세지 않았다.
 */
data class DisclosureCountView(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate,
    val to: LocalDate,
    val complete: Boolean,
    /** DART `list.json` 호출 수. */
    val calls: Int,
    val windowsPlanned: Int,
    val windowsFetched: Int,
    /** 받은 공시 줄 수(시장 전체, 상장 여부 무관). */
    val rows: Int,
    /** 공시 종류로 나뉘어 저장한 공시 수(시장 전체). */
    val stored: Int,
    val failures: List<DisclosureFetchFailureView>,
    /** INDEX_MEMBERS_KR, SCORING_TARGETS_KR, KOSPI, KOSDAQ 차례다. */
    val groups: List<DisclosureGroupCountView>,
    /** 말머리를 뗀 이름 가운데 [nameKeywords] 하나라도 든 것. 많이 나온 것부터다. */
    val names: List<DisclosureNameCountView>,
    val namesTruncated: Boolean,
    val nameKeywords: List<String>,
    val note: String,
)

data class DisclosureFetchFailureView(
    val windowFrom: LocalDate,
    val windowTo: LocalDate,
    val page: Int,
    val reason: String,
)

/** [symbols]는 종목 목록으로 정한 묶음(구성 종목, 채점 대상)의 종목 수이고, 시장 구분(KOSPI, KOSDAQ)으로 정한 묶음은 null이다. [byYear]는 종류마다 접수일의 해별 건수다. */
data class DisclosureGroupCountView(
    val group: String,
    val symbols: Int?,
    val counts: Map<String, Int>,
    val byYear: Map<String, Map<Int, Int>>,
)

/** [count]는 말머리 없이 나온 수, [tagged]는 정정 등 말머리가 붙어 신호가 아닌 수, [kind]는 말머리 없는 이름의 분류(없으면 null)다. */
data class DisclosureNameCountView(
    val name: String,
    val count: Int,
    val tagged: Int,
    val kind: String?,
)

/**
 * 공시 신호 채점(ADR-0034 2단계). [targets]는 오늘 기준 국내 구성 종목 수다(생존 편향).
 * [disclosures]는 기간 안의 지금 이름 목록 버전([kindRuleVersion]) 공시 수이고 [outsideTargets]는 그중 구성 종목 밖이라 채점하지 않은 수다.
 */
data class DisclosureScoreView(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val kindRuleVersion: String,
    val from: LocalDate,
    val to: LocalDate,
    val targets: Int,
    val targetsWithBars: Int,
    val disclosures: Int,
    val outsideTargets: Int,
    /** SHAREHOLDER_RETURN, SUPPLY_CONTRACT, DILUTION 차례다. */
    val kinds: List<DisclosureKindScoreView>,
    val note: String,
)

/**
 * 수익률은 퍼센트이고 초과수익은 국내 구성 종목 균등 평균 대비다. 평균과 신뢰구간은 진입일별 평균으로 낸다.
 * [use]가 ENTRY면 평균과 [confidencePct] 신뢰구간 하한이 0보다 커야 하고, GATE(사지 않기)면 평균과 상한이 0보다 작아야 한다.
 * [checks]의 키는 signals, mean, ci이고 [bothHalves]면 halves가 더 있다.
 */
data class DisclosureKindScoreView(
    val kind: String,
    val use: String,
    val minSignals: Int,
    /** "95" 또는 "97.5". 진입 후보는 본페로니로 나눈 97.5%다(ADR-0034 3절, DisclosureScoreCriteria). */
    val confidencePct: String,
    val bothHalves: Boolean,
    val checks: Map<String, Boolean>,
    val passed: Boolean,
    val signals: Int,
    val days: Int,
    val meanExcessOverMembersPct: BigDecimal?,
    val ci95LowerPct: BigDecimal?,
    val ci95UpperPct: BigDecimal?,
    val ci975LowerPct: BigDecimal?,
    val ci975UpperPct: BigDecimal?,
    val firstHalfMeanPct: BigDecimal?,
    val secondHalfMeanPct: BigDecimal?,
    val detected: Int,
    /** 같은 종류·종목의 앞 채점용 거래가 청산되기 전(청산일 포함)에 접수되어 채점하지 않은 공시. */
    val overlapping: Int,
    val unfinished: Int,
    /** 그 종목의 일봉을 받지 못해 채점하지 않은 공시. */
    val withoutBars: Int,
    /** 시장의 다음 거래일에 그 종목 봉이 없어(거래 정지 등) 사지 않은 공시. */
    val entryMissing: Int,
    val unscored: Int,
    /** STOP_LOSS, MAX_HOLDING. 숫자는 DisclosureOutcomeService의 상수다(ADR-0034 2절). */
    val exits: Map<String, Int>,
    /** 최근 것부터 종류마다 최대 500건이다. 통계는 모두로 낸다. */
    val scored: List<ScoredDisclosureView>,
    val scoredTruncated: Boolean,
)

data class ScoredDisclosureView(
    val rceptNo: String,
    val symbol: String,
    val receivedOn: LocalDate,
    val entryDate: LocalDate,
    val entryPrice: BigDecimal,
    val stopPrice: BigDecimal,
    val exitDate: LocalDate,
    val exitPoint: String,
    val exitPrice: BigDecimal,
    val exit: String,
    val heldTradingDays: Int,
    val netReturnPct: BigDecimal,
    val membersReturnPct: BigDecimal,
    val excessOverMembersPct: BigDecimal,
)
