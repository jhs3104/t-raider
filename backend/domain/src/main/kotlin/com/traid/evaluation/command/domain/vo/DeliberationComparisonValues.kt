package com.traid.evaluation.command.domain.vo

/**
 * 협의 하나의 채점된 짝 (ADR-0022 4절): 같은 협의의 초안과 최종을 같은 방법(5거래일 초과수익)으로 잰 적중.
 * [challenged]는 agent가 정한 "반박 있음"을 그대로 받고, [challenges]는 반박 코드(`NONE` 제외)의 저장된 문자열이다(evaluation은 agent의 enum을 가져오지 않는다).
 */
data class DeliberationPair(
    val challenged: Boolean,
    val challenges: List<String>,
    val followUp: String?,
    val draftHit: Boolean,
    val finalHit: Boolean,
)

/** 짝을 모은 한 줄. [finalBetter]는 최종만 적중, [finalWorse]는 초안만 적중이다. */
data class PairTally(
    val group: String,
    val key: String,
    val n: Int,
    val draftHits: Int,
    val finalHits: Int,
    val finalBetter: Int,
    val finalWorse: Int,
)

/** 검토 에이전트 자체의 적중: 반박한 협의에서 초안이 틀림(반박이 맞음), 반박하지 않은 협의에서 초안이 맞음. */
data class ReviewTally(
    val challengedN: Int,
    val challengeRight: Int,
    val unchallengedN: Int,
    val noChallengeRight: Int,
)
