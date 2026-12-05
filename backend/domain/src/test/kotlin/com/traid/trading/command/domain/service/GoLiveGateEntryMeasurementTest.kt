package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.EntryPaths
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.JudgmentSampleFacts
import com.traid.trading.command.domain.vo.ModelCheckFacts
import com.traid.trading.command.domain.vo.OpinionRule
import com.traid.trading.command.domain.vo.OpinionSampleFacts
import com.traid.trading.command.domain.vo.PaperFacts
import com.traid.trading.command.domain.vo.PullbackRule
import com.traid.trading.command.domain.vo.ReboundRule
import com.traid.trading.command.domain.vo.RuleSet
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ADR-0035 2b: 뉴스 경로가 모두 꺼져도 켜진 진입 경로의 측정 통과(ADR-0033·0034)가 필수로 남는다. */
class GoLiveGateEntryMeasurementTest {
    private fun bd(s: String) = BigDecimal(s)

    private val goodJudgments = JudgmentSampleFacts("jev", 300, bd("0.01"), bd("0.002"), 40, 30, bd("0.3"), bd("0.5"))
    private val goodOpinions = OpinionSampleFacts("ollama:qwen3:30b", "opinion-v3", 300, bd("0.01"), bd("0.001"), 20, 15)
    private val paper = PaperFacts(30, "2026-10-01", 50, 40, bd("1000"), 0, 0)
    private val check = ModelCheckFacts(100, 100, 100, true)

    private fun evaluate(paths: EntryPaths) = GoLiveGateService.evaluate(check, goodJudgments, paper, goodOpinions, paths)

    private fun measurement(paths: EntryPaths) = evaluate(paths).filter { it.id.startsWith(GoLiveGateService.ENTRY_MEASUREMENT_PREFIX) }

    @Test
    fun withAllNewsPathsOffTheChartPathsStillNeedTheirMeasurementAndTheGateStaysShut() {
        val paths = EntryPaths(judgment = false, opinion = false, measured = listOf("entry.breakout", "entry.pullback"))
        val criteria = evaluate(paths)
        val m = measurement(paths)
        assertEquals(2, m.size)
        assertTrue(m.all { it.required && !it.met }, "$m")
        assertFalse(GoLiveGateService.allMet(criteria))
        assertTrue(criteria.filter { it.id.startsWith("judgment_") || it.id.startsWith("opinion_") }.none { it.required })
    }

    @Test
    fun eachEnabledEntryPathHasItsOwnCriterion() {
        val m = measurement(EntryPaths(judgment = false, opinion = false, measured = listOf("entry.breakout", "entry.pullback")))
        assertEquals(listOf("entry_measurement:entry.breakout", "entry_measurement:entry.pullback"), m.map { it.id })
        assertTrue(m.all { it.title.startsWith("진입 경로 측정 통과(ADR-0033·0034)") }, "${m.map { it.title }}")
        assertTrue(m[0].title.endsWith("entry.breakout") && m[1].title.endsWith("entry.pullback"))
        assertTrue(m.all { it.current == null && it.target == null })
        assertTrue(m.all { "이어지지 않아" in it.note }, "${m.map { it.note }}")
        assertTrue(measurement(EntryPaths(judgment = true, opinion = false, measured = listOf("entry.breakout"))).single().required)
    }

    @Test
    fun theMeasurementIsRequiredWhateverTheNewsSwitchesSay() {
        for (judgment in listOf(true, false)) {
            for (opinion in listOf(true, false)) {
                val m = measurement(EntryPaths(judgment, opinion, measured = listOf("entry.pullback")))
                assertTrue(m.single().required && !m.single().met, "judgment=$judgment opinion=$opinion")
            }
        }
    }

    @Test
    fun withoutAnyMeasuredPathThereIsNoMeasurementCriterion() {
        assertTrue(measurement(EntryPaths(judgment = true, opinion = false)).isEmpty())
    }

    @Test
    fun unreadableRulesCountEveryChartEntryPathAsOn() {
        val m = measurement(EntryPaths.ALL)
        assertTrue(
            m.map { it.id }.containsAll(listOf("entry_measurement:entry.breakout", "entry_measurement:entry.pullback")),
            "${m.map { it.id }}",
        )
        assertTrue(EntryPaths.ALL.judgment && EntryPaths.ALL.opinion)
        val everyChartPathOn =
            RuleSet(
                version = "v",
                primaryModel = "jev",
                breakout = BreakoutRule(enabled = true),
                pullback = PullbackRule(enabled = true),
                rebound = ReboundRule(enabled = true),
            )
        assertEquals(EntryPaths.of(everyChartPathOn).measured, EntryPaths.ALL.measured, "ALL comes from the same list as of()")
    }

    @Test
    fun theEntryPathsComeFromTheRuleSwitches() {
        val shippedLike =
            RuleSet(
                version = "v",
                primaryModel = "jev",
                entry = EntryRule(enabled = false),
                breakout = BreakoutRule(enabled = true),
                pullback = PullbackRule(enabled = true),
            )
        val both = EntryPaths.of(shippedLike)
        assertEquals(EntryPaths(judgment = false, opinion = false, measured = listOf("entry.breakout", "entry.pullback")), both)
        assertEquals(
            listOf("entry_measurement:entry.breakout", "entry_measurement:entry.pullback"),
            measurement(both).map { it.id },
        )
        val pullbackOff = EntryPaths.of(shippedLike.copy(pullback = PullbackRule(enabled = false)))
        assertEquals(listOf("entry_measurement:entry.breakout"), measurement(pullbackOff).map { it.id })
        val newsOnly = EntryPaths.of(RuleSet(version = "v", primaryModel = "jev", opinion = OpinionRule(enabled = true, model = "m")))
        assertEquals(EntryPaths(judgment = true, opinion = true), newsOnly)
    }

    @Test
    fun theExistingNumbersAreNotChanged() {
        val c = evaluate(EntryPaths(judgment = false, opinion = false, measured = listOf("entry.breakout"))).associateBy { it.id }
        assertEquals(0, GoLiveGateService.MIN_PROBABILITY.compareTo(bd("0.8")))
        assertEquals(300, c.getValue("judgment_sample_size").target!!.toInt())
        assertEquals(300, c.getValue("opinion_sample_size").target!!.toInt())
        assertEquals(28, c.getValue("paper_days").target!!.toInt())
        assertEquals(30, c.getValue("paper_closed_trades").target!!.toInt())
    }
}
