package com.traid.evaluation.query

import java.math.BigDecimal
import java.time.Instant

/**
 * 에이전트 하나(와 변형, 모델, 프롬프트 버전, 지평)의 적중률 (ADR-0021 9절). 판단 보류·unknown과 늦은 메시지는 적중률에서 빼고 수만 센다.
 * [agent]는 DISCLOSURE, MARKET_MOOD, TRADE_OPINION, [variant]는 main, combined, numeric, llm, draft(협의의 초안)이다. 수익률은 소수 비율이다.
 */
data class AgentAccuracyRowView(
    val agent: String,
    val variant: String,
    val modelId: String,
    val promptVersion: String,
    val horizonDays: Int,
    /** 적중률에 넣은 수(보류·늦음 아님, 채점됨). */
    val judged: Int,
    val hits: Int,
    val hitRate: BigDecimal?,
    val withheld: Int,
    val late: Int,
    val meanExcess: BigDecimal?,
)

/** 분위기의 "늘 risk_on" 기준선: 같은 기간 그 시장 지수가 오른 날의 비율. */
data class MoodBaselineView(
    val market: String,
    val days: Int,
    val upDays: Int,
    val upRate: BigDecimal?,
)

/**
 * 판정 경로와 의견 경로의 독립 비교 한 줄 (ADR-0021 9절 1번). [path]는 judgment 또는 opinion, [label]은 positive·negative(판정), buy·sell(의견).
 * 판정 표본 = 주 판정자의 매매 가능 판정, 확률 0.8 이상. 의견 표본 = 확률 0.8 이상, 판단 보류·늦음 아님. 5거래일.
 * 판정은 기사 발행 시각의 가격으로, 의견은 의견 시각의 가격으로 잰다(판정이 같은 사건에서 유리한 가격에 채점된다).
 */
data class PathSampleView(
    val path: String,
    val label: String,
    val n: Int,
    val hitRate: BigDecimal?,
    val meanExcess: BigDecimal?,
    val meanNetExcess: BigDecimal?,
    val ci95LowerNetExcess: BigDecimal?,
    val symbols: Int,
    val days: Int,
)

/** 같은 사건 비교 (9절 2번): 의견을 부른 묶음마다 (첫 기사의 주 판정자 판정, 그 의견)의 짝. 일치표 한 칸과 그 짝 위의 각자 적중. */
data class SameEventCellView(
    /** positive, negative, neutral, withheld(판단 보류), none(판정 없음). */
    val judgment: String,
    /** buy, sell, hold. */
    val opinion: String,
    val pairs: Int,
    val judgmentScored: Int,
    val judgmentHits: Int,
    val opinionScored: Int,
    val opinionHits: Int,
)

/**
 * 협의의 초안과 최종 짝 한 줄 (ADR-0022 4절). 같은 협의, 같은 사건의 초안과 최종을 둘 다 5거래일로 채점한 짝만 센다(늦은 것 제외).
 * [group]은 all(완료된 협의 전부), review(key challenged·unchallenged), challenge(key = 반박 코드), followUp(key = 실행한 되묻기)이다.
 * [finalBetter]는 최종만 적중한 짝, [finalWorse]는 초안만 적중한 짝이다.
 */
data class DeliberationPairRowView(
    val group: String,
    val key: String,
    val n: Int,
    val draftHits: Int,
    val finalHits: Int,
    val draftHitRate: BigDecimal?,
    val finalHitRate: BigDecimal?,
    val finalBetter: Int,
    val finalWorse: Int,
    val finalBetterRate: BigDecimal?,
)

/** 검토 에이전트 자체의 적중: 반박이 있었던 협의에서 초안이 틀린 비율(반박이 맞음), 반박이 없었던 협의에서 초안이 맞은 비율. */
data class ReviewHitsView(
    val challengedN: Int,
    val challengeRight: Int,
    val challengeRightRate: BigDecimal?,
    val unchallengedN: Int,
    val noChallengeRight: Int,
    val noChallengeRightRate: BigDecimal?,
)

data class DeliberationComparisonView(
    val rows: List<DeliberationPairRowView>,
    val review: ReviewHitsView,
    val notes: List<String>,
) {
    companion object {
        val EMPTY = DeliberationComparisonView(emptyList(), ReviewHitsView(0, 0, null, 0, 0, null), emptyList())
    }
}

data class AgentAccuracyView(
    val rows: List<AgentAccuracyRowView>,
    val moodBaseline: List<MoodBaselineView>,
    /** 비교 기간의 시작: 의견 `opinion-v1`을 처음 저장한 날. 의견이 없으면 null(비교 표는 비어 있다). */
    val comparisonSince: Instant?,
    val independent: List<PathSampleView>,
    val sameEvent: List<SameEventCellView>,
    /** 비교 화면에 적을 한계. */
    val notes: List<String>,
    /** 협의의 초안 vs 최종 (ADR-0022 4절). */
    val deliberation: DeliberationComparisonView = DeliberationComparisonView.EMPTY,
)

interface AgentAccuracyQuery {
    fun accuracy(): AgentAccuracyView
}

/**
 * 비교 표의 비용 가정(왕복 퍼센트, 0.3 = 0.3%, 국내·미국). 규칙 파일(trading)이 정하므로 밖에서 받는다. 없으면 ADR-0016 기본값을 쓴다.
 */
fun interface ComparisonCosts {
    fun roundTripPct(): Pair<BigDecimal, BigDecimal>

    companion object {
        val DEFAULT = ComparisonCosts { BigDecimal("0.3") to BigDecimal("0.5") }
    }
}
