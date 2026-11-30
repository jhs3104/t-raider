package com.traid.evaluation.command.domain.vo

/** 같은 협의의 초안과 최종을 같은 방법(5거래일 초과수익)으로 잰 적중(ADR-0022 4절). */
data class DeliberationPair(
    val challenged: Boolean,
    val challenges: List<String>,
    val followUp: String?,
    val draftHit: Boolean,
    val finalHit: Boolean,
)

data class PairTally(
    val group: String,
    val key: String,
    val n: Int,
    val draftHits: Int,
    val finalHits: Int,
    val finalBetter: Int,
    val finalWorse: Int,
)

/** 반박한 협의에서 초안이 틀렸거나, 반박하지 않은 협의에서 초안이 맞으면 검토 에이전트의 적중이다. */
data class ReviewTally(
    val challengedN: Int,
    val challengeRight: Int,
    val unchallengedN: Int,
    val noChallengeRight: Int,
)
