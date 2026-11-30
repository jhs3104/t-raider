package com.traid.evaluation.command.domain.service

import com.traid.evaluation.command.domain.vo.DeliberationPair
import com.traid.evaluation.command.domain.vo.PairTally
import com.traid.evaluation.command.domain.vo.ReviewTally
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class DeliberationComparisonServiceTest {
    private val pairs =
        listOf(
            // 반박 MOOD_AGAINST, 되묻기 LONGER_CHART: 초안 틀림 → 최종 맞음
            DeliberationPair(true, listOf("MOOD_AGAINST"), "LONGER_CHART", draftHit = false, finalHit = true),
            // 반박 MOOD_AGAINST + CHART_EXTENDED, 되묻기 없음: 초안 맞음 → 최종 틀림
            DeliberationPair(true, listOf("MOOD_AGAINST", "CHART_EXTENDED"), null, draftHit = true, finalHit = false),
            // 반박 없음(초안 복사): 같은 결과
            DeliberationPair(false, emptyList(), null, draftHit = true, finalHit = true),
            DeliberationPair(false, emptyList(), null, draftHit = false, finalHit = false),
        )

    @Test
    fun rowsPairDraftAndFinalByGroup() {
        val rows = DeliberationComparisonService.rows(pairs).associateBy { it.group to it.key }
        assertEquals(PairTally("all", "all", 4, 2, 2, 1, 1), rows["all" to "all"])
        assertEquals(PairTally("review", "challenged", 2, 1, 1, 1, 1), rows["review" to "challenged"])
        assertEquals(PairTally("review", "unchallenged", 2, 1, 1, 0, 0), rows["review" to "unchallenged"])
        assertEquals(PairTally("challenge", "MOOD_AGAINST", 2, 1, 1, 1, 1), rows["challenge" to "MOOD_AGAINST"])
        assertEquals(PairTally("challenge", "CHART_EXTENDED", 1, 1, 0, 0, 1), rows["challenge" to "CHART_EXTENDED"])
        assertEquals(PairTally("followUp", "LONGER_CHART", 1, 0, 1, 1, 0), rows["followUp" to "LONGER_CHART"])
        assertEquals(null, rows["challenge" to "NONE"])
    }

    @Test
    fun reviewHitsCountWhetherTheChallengeWasRight() {
        // 반박한 협의 2건 중 초안이 틀린 것 1건, 반박하지 않은 협의 2건 중 초안이 맞은 것 1건
        assertEquals(ReviewTally(2, 1, 2, 1), DeliberationComparisonService.review(pairs))
    }
}
