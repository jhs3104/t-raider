package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.EntryPaths
import com.traid.trading.command.domain.vo.GoLiveCriterion
import com.traid.trading.command.domain.vo.JudgmentSampleFacts
import com.traid.trading.command.domain.vo.ModelCheckFacts
import com.traid.trading.command.domain.vo.OpinionSampleFacts
import com.traid.trading.command.domain.vo.PaperFacts
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GoLiveGatePathsTest {
    private fun bd(s: String) = BigDecimal(s)

    private val goodJudgments = JudgmentSampleFacts("jev", 300, bd("0.01"), bd("0.002"), 40, 30, bd("0.3"), bd("0.5"))
    private val noJudgments = JudgmentSampleFacts("jev", 10, null, null, 1, 1, bd("0.3"), bd("0.5"))

    private fun opinions(
        scored: Int,
        mean: String?,
        lower: String?,
    ) = OpinionSampleFacts("ollama:qwen3:30b", "opinion-v1", scored, mean?.let(::bd), lower?.let(::bd), 20, 15)

    private val paper = PaperFacts(30, "2026-10-01", 50, 40, bd("1000"), 0, 0)
    private val check = ModelCheckFacts(100, 100, 100, true)

    private fun criteria(
        sample: JudgmentSampleFacts,
        opinion: OpinionSampleFacts?,
        paths: EntryPaths,
    ) = GoLiveGateService.evaluate(check, sample, paper, opinion, paths).associateBy { it.id }

    private fun condition2Met(c: Map<String, GoLiveCriterion>) =
        c.values
            .filter { it.id.startsWith("judgment_") || it.id.startsWith("opinion_") }
            .filter { it.required }
            .all { it.met }

    @Test
    fun withOnlyTheJudgmentPathOnCriterion2IsExactlyAsBefore() {
        val c = criteria(goodJudgments, opinions(0, null, null), EntryPaths(judgment = true, opinion = false))
        assertTrue(condition2Met(c))
        assertFalse(c.getValue("opinion_sample_size").required)
        assertFalse(c.getValue("opinion_sample_size").met)
        assertTrue(c.getValue("judgment_sample_size").required)
        val old =
            GoLiveGateService
                .evaluate(
                    check,
                    goodJudgments,
                    paper,
                    paths = EntryPaths(judgment = true, opinion = false),
                ).associateBy {
                    it.id
                }
        assertEquals(c.filterKeys { it.startsWith("judgment_") }, old.filterKeys { it.startsWith("judgment_") })
    }

    @Test
    fun withBothPathsOnBothSamplesMustPass() {
        val paths = EntryPaths(judgment = true, opinion = true)
        assertFalse(condition2Met(criteria(goodJudgments, opinions(299, "0.01", "0.001"), paths)))
        assertFalse(condition2Met(criteria(goodJudgments, opinions(300, "0.01", "-0.001"), paths)))
        assertFalse(condition2Met(criteria(goodJudgments, opinions(300, "-0.001", null), paths)))
        assertFalse(condition2Met(criteria(noJudgments, opinions(300, "0.01", "0.001"), paths)))
        assertTrue(condition2Met(criteria(goodJudgments, opinions(300, "0.01", "0.001"), paths)))
    }

    @Test
    fun withOnlyTheOpinionPathOnTheJudgmentSampleIsComparisonOnly() {
        val c = criteria(noJudgments, opinions(300, "0.01", "0.001"), EntryPaths(judgment = false, opinion = true))
        assertTrue(condition2Met(c))
        assertFalse(c.getValue("judgment_sample_size").required)
        assertTrue(c.getValue("opinion_net_excess_ci_lower").required)
    }

    @Test
    fun theOpinionTargetsAreTheSameNumbersAndAreNotLowered() {
        val c = criteria(goodJudgments, opinions(0, null, null), EntryPaths.ALL)
        assertEquals(300, c.getValue("opinion_sample_size").target!!.toInt())
        assertEquals(0, c.getValue("opinion_net_excess_mean").target!!.signum())
        assertEquals(0, c.getValue("opinion_net_excess_ci_lower").target!!.signum())
        assertFalse(criteria(goodJudgments, null, EntryPaths.ALL).getValue("opinion_sample_size").met)
    }

    @Test
    fun theManualCriteriaStillBlockGoingLive() {
        val c = GoLiveGateService.evaluate(check, goodJudgments, paper, opinions(300, "0.01", "0.001"), EntryPaths.ALL)
        assertFalse(GoLiveGateService.allMet(c))
        assertTrue(c.filter { it.unit == "manual" }.all { it.required && !it.met })
    }
}
