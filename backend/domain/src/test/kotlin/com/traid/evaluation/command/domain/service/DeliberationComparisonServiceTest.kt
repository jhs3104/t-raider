package com.traid.evaluation.command.domain.service

import com.traid.evaluation.command.domain.vo.DeliberationPair
import com.traid.evaluation.command.domain.vo.PairTally
import com.traid.evaluation.command.domain.vo.ReviewTally
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class DeliberationComparisonServiceTest {
    private val pairs =
        listOf(
            DeliberationPair(true, listOf("MOOD_AGAINST"), "LONGER_CHART", draftHit = false, finalHit = true),
            DeliberationPair(true, listOf("MOOD_AGAINST", "CHART_EXTENDED"), null, draftHit = true, finalHit = false),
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
        assertEquals(ReviewTally(2, 1, 2, 1), DeliberationComparisonService.review(pairs))
    }
}
