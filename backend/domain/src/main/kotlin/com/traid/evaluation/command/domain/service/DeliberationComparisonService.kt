package com.traid.evaluation.command.domain.service

import com.traid.evaluation.command.domain.vo.DeliberationPair
import com.traid.evaluation.command.domain.vo.PairTally
import com.traid.evaluation.command.domain.vo.ReviewTally

/**
 * 협의가 실제로 나은지 재는 표 (ADR-0022 4절). 추가 LLM 호출 없이 같은 사건·같은 시각의 초안과 최종을 짝으로 비교한다.
 * 줄: 전체, 반박 있음/없음, 반박 코드별, 되묻기 종류별. 순서는 화면이 그대로 쓴다.
 */
object DeliberationComparisonService {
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
