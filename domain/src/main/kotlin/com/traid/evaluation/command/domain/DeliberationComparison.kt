package com.traid.evaluation.command.domain

/**
 * 협의 하나의 채점된 짝 (ADR-0022 4절): 같은 협의의 초안과 최종을 같은 방법(5거래일 초과수익)으로 잰 적중.
 * [challenges]와 [followUp]은 저장된 문자열 그대로다(evaluation은 agent의 enum을 가져오지 않는다). `NONE`은 반박 없음이다.
 */
data class DeliberationPair(
    val challenges: List<String>,
    val followUp: String?,
    val draftHit: Boolean,
    val finalHit: Boolean,
) {
    val challenged: Boolean get() = challenges.any { it != NO_CHALLENGE }

    companion object {
        const val NO_CHALLENGE = "NONE"
    }
}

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

/**
 * 협의가 실제로 나은지 재는 표 (ADR-0022 4절). 추가 LLM 호출 없이 같은 사건·같은 시각의 초안과 최종을 짝으로 비교한다.
 * 줄: 전체, 반박 있음/없음, 반박 코드별, 되묻기 종류별. 순서는 화면이 그대로 쓴다.
 */
object DeliberationComparison {
    const val GROUP_ALL = "all"
    const val GROUP_REVIEW = "review"
    const val GROUP_CHALLENGE = "challenge"
    const val GROUP_FOLLOW_UP = "followUp"
    const val CHALLENGED = "challenged"
    const val UNCHALLENGED = "unchallenged"

    fun rows(pairs: List<DeliberationPair>): List<PairTally> {
        val out = mutableListOf(tally(GROUP_ALL, GROUP_ALL, pairs))
        out += tally(GROUP_REVIEW, CHALLENGED, pairs.filter { it.challenged })
        out += tally(GROUP_REVIEW, UNCHALLENGED, pairs.filter { !it.challenged })
        pairs
            .flatMap { p ->
                p.challenges
                    .filter { it != DeliberationPair.NO_CHALLENGE }
                    .distinct()
                    .map { it to p }
            }.groupBy({ it.first }, { it.second })
            .toSortedMap()
            .forEach { (code, list) -> out += tally(GROUP_CHALLENGE, code, list) }
        pairs
            .filter { it.followUp != null }
            .groupBy { it.followUp!! }
            .toSortedMap()
            .forEach { (code, list) -> out += tally(GROUP_FOLLOW_UP, code, list) }
        return out
    }

    fun review(pairs: List<DeliberationPair>): ReviewTally {
        val challenged = pairs.filter { it.challenged }
        val unchallenged = pairs.filter { !it.challenged }
        return ReviewTally(challenged.size, challenged.count { !it.draftHit }, unchallenged.size, unchallenged.count { it.draftHit })
    }

    private fun tally(
        group: String,
        key: String,
        list: List<DeliberationPair>,
    ) = PairTally(
        group = group,
        key = key,
        n = list.size,
        draftHits = list.count { it.draftHit },
        finalHits = list.count { it.finalHit },
        finalBetter = list.count { it.finalHit && !it.draftHit },
        finalWorse = list.count { it.draftHit && !it.finalHit },
    )
}
