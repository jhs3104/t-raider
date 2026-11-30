package com.traid.evaluation.query

import java.math.BigDecimal
import java.time.Instant

/** ADR-0021 9절: 판단 보류·unknown과 늦은 메시지는 적중률에서 빼고 수만 센다. */
data class AgentAccuracyRowView(
    val agent: String,
    val variant: String,
    val modelId: String,
    val promptVersion: String,
    val horizonDays: Int,
    val judged: Int,
    val hits: Int,
    val hitRate: BigDecimal?,
    val withheld: Int,
    val late: Int,
    val meanExcess: BigDecimal?,
)

/** "늘 risk_on" 기준선: 같은 기간 그 시장 지수가 오른 날의 비율. */
data class MoodBaselineView(
    val market: String,
    val days: Int,
    val upDays: Int,
    val upRate: BigDecimal?,
)

/** ADR-0021 9절 1번. 판정·의견 모두 확률 0.8 이상, 5거래일. 판정은 기사 발행 시각의 가격으로, 의견은 의견 시각의 가격으로 잰다. */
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

/** ADR-0021 9절 2번: 의견을 부른 묶음마다 (첫 기사의 주 판정자 판정, 그 의견)의 짝. */
data class SameEventCellView(
    val judgment: String,
    val opinion: String,
    val pairs: Int,
    val judgmentScored: Int,
    val judgmentHits: Int,
    val opinionScored: Int,
    val opinionHits: Int,
)

/** ADR-0022 4절: 같은 협의의 초안과 최종을 둘 다 5거래일로 채점한 짝만 센다(늦은 것 제외). */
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

/** 반박이 있었던 협의에서 초안이 틀린 비율, 반박이 없었던 협의에서 초안이 맞은 비율. */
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
    val comparisonSince: Instant?,
    val independent: List<PathSampleView>,
    val sameEvent: List<SameEventCellView>,
    val notes: List<String>,
    val deliberation: DeliberationComparisonView = DeliberationComparisonView.EMPTY,
)

interface AgentAccuracyQuery {
    fun accuracy(): AgentAccuracyView
}

/** 왕복 퍼센트(0.3 = 0.3%). 없으면 ADR-0016 기본값을 쓴다. */
fun interface ComparisonCosts {
    fun roundTripPct(): Pair<BigDecimal, BigDecimal>

    companion object {
        val DEFAULT = ComparisonCosts { BigDecimal("0.3") to BigDecimal("0.5") }
    }
}
