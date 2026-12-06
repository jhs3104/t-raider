package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.EntryPaths
import com.traid.trading.command.domain.vo.JudgmentSampleFacts
import com.traid.trading.command.domain.vo.ModelCheckFacts
import com.traid.trading.command.domain.vo.PaperFacts
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoLiveGateServiceTest {
    private fun bd(s: String) = BigDecimal(s)

    private fun sample(
        scored: Int = 0,
        mean: String? = null,
        lower: String? = null,
    ) = JudgmentSampleFacts("jev", scored, mean?.let(::bd), lower?.let(::bd), 3, 5, bd("0.3"), bd("0.5"))

    private fun paper(
        days: Long = 0,
        first: String? = null,
        orders: Int = 0,
        trades: Int = 0,
        pnl: String = "0",
        unrecorded: Int = 0,
        pendingFx: Int = 0,
    ) = PaperFacts(days, first, orders, trades, bd(pnl), unrecorded, pendingFx)

    private fun gate(
        sample: JudgmentSampleFacts = sample(),
        paper: PaperFacts = paper(),
        check: ModelCheckFacts? = null,
    ) = GoLiveGateService.evaluate(check, sample, paper, paths = EntryPaths(judgment = true, opinion = false)).associateBy { it.id }

    @Test
    fun theThresholdsAreTheAdr0016Numbers() {
        val g = gate()
        assertEquals(300, g.getValue("judgment_sample_size").target!!.toInt())
        assertEquals(28, g.getValue("paper_days").target!!.toInt())
        assertEquals(30, g.getValue("paper_closed_trades").target!!.toInt())
        assertEquals(0, bd("0.8").compareTo(GoLiveGateService.MIN_PROBABILITY))
    }

    @Test
    fun nothingIsMetWithoutData_andNoDataMeansCurrentIsNull() {
        val g = gate()
        assertTrue(g.values.none { it.met })
        assertNull(g.getValue("judgment_net_excess_mean").current)
        assertNull(g.getValue("judgment_net_excess_ci_lower").current)
        assertNull(g.getValue("paper_days").current)
        assertNull(g.getValue("paper_net_pnl").current)
        assertNull(g.getValue("orders_without_record").current)
        assertEquals(0, g.getValue("judgment_sample_size").current!!.toInt())
    }

    @Test
    fun theSampleNeedsEnoughJudgmentsAndBothTheMeanAndTheLowerBoundAboveZero() {
        val enough = gate(sample = sample(300, "0.012", "0.004"))
        assertTrue(enough.getValue("judgment_sample_size").met)
        assertTrue(enough.getValue("judgment_net_excess_mean").met)
        assertTrue(enough.getValue("judgment_net_excess_ci_lower").met)
        assertEquals(0, bd("1.200").compareTo(enough.getValue("judgment_net_excess_mean").current))
        val thin = gate(sample = sample(299, "0.012", "-0.001"))
        assertEquals(false, thin.getValue("judgment_sample_size").met)
        assertEquals(false, thin.getValue("judgment_net_excess_ci_lower").met)
        assertEquals(false, gate(sample = sample(400, "-0.001", "-0.01")).getValue("judgment_net_excess_mean").met)
    }

    @Test
    fun paperCriteria() {
        val g = gate(paper = paper(28, Instant.EPOCH.toString(), 40, 30, "1500", 0))
        assertTrue(g.getValue("paper_days").met)
        assertTrue(g.getValue("paper_closed_trades").met)
        assertTrue(g.getValue("paper_net_pnl").met)
        assertTrue(g.getValue("orders_without_record").met)
        val bad = gate(paper = paper(27, Instant.EPOCH.toString(), 40, 29, "-1", 2))
        assertTrue(bad.values.filter { it.id.startsWith("paper_") || it.id == "orders_without_record" }.none { it.met })
    }

    @Test
    fun manualItemsAreNeverMetAndTheGateNeverOpensByItself() {
        val all =
            GoLiveGateService.evaluate(
                ModelCheckFacts(100, 100, 100, true),
                sample(1000, "0.02", "0.01"),
                paper(60, "x", 100, 100, "9999", 0),
                paths = EntryPaths(judgment = true, opinion = false),
            )
        val manual = all.filter { it.unit == "manual" }
        assertEquals(setOf("kill_switch_drill", "broker_protective_orders", "user_switch"), manual.map { it.id }.toSet())
        assertTrue(manual.none { it.met })
        assertEquals(false, GoLiveGateService.allMet(all))
    }

    /** ADR-0037: TEAM 장부는 모의 전용이다. 다른 기준이 모두 채워져도, 어느 진입 경로가 켜져 있든 이 필수 항목은 채워지지 않는다. */
    @Test
    fun theTeamBookItemIsRequiredAndNeverMet() {
        val pathSets =
            listOf(
                EntryPaths(judgment = true, opinion = false),
                EntryPaths(judgment = false, opinion = false),
                EntryPaths(judgment = true, opinion = true),
                EntryPaths.ALL,
            )
        for (paths in pathSets) {
            val all =
                GoLiveGateService.evaluate(
                    ModelCheckFacts(100, 100, 100, true),
                    sample(1000, "0.02", "0.01"),
                    paper(60, "x", 100, 100, "9999", 0),
                    paths = paths,
                )
            val team = all.single { it.id == GoLiveGateService.TEAM_BOOK_PAPER_ONLY }
            assertEquals("team_book_paper_only", team.id)
            assertTrue(team.required, "required for $paths")
            assertEquals(false, team.met, "never met for $paths")
            assertEquals(false, GoLiveGateService.allMet(all))
            assertEquals(false, GoLiveGateService.allMet(all.map { if (it.id == team.id) it else it.copy(met = true) }))
        }
        val nothing = GoLiveGateService.evaluate(null, sample(), paper(), paths = EntryPaths(judgment = false, opinion = false))
        assertEquals(false, nothing.single { it.id == GoLiveGateService.TEAM_BOOK_PAPER_ONLY }.met)
    }

    @Test
    fun textIsKoreanAndIdsAreStable() {
        val all = GoLiveGateService.evaluate(null, sample(), paper(), paths = EntryPaths(judgment = true, opinion = false))
        assertEquals(
            listOf(
                "model_check_gate",
                "judgment_sample_size",
                "judgment_net_excess_mean",
                "judgment_net_excess_ci_lower",
                "opinion_sample_size",
                "opinion_net_excess_mean",
                "opinion_net_excess_ci_lower",
                "paper_days",
                "paper_closed_trades",
                "paper_net_pnl",
                "orders_without_record",
                "kill_switch_drill",
                "broker_protective_orders",
                "team_book_paper_only",
                "user_switch",
            ),
            all.map { it.id },
        )
        assertTrue(all.all { c -> c.title.any { it in '가'..'힣' } && c.note.any { it in '가'..'힣' } })
        assertTrue(all.all { it.unit in setOf("건", "일", "원", "%", "manual", "고정") })
    }

    @Test
    fun paperNetPnlIsNotMetWhileFillsWaitForTheExchangeRate() {
        val waiting = gate(paper = paper(days = 30, first = "2026-10-01", orders = 40, trades = 35, pnl = "50000", pendingFx = 2))
        val c = waiting.getValue("paper_net_pnl")
        assertEquals(false, c.met)
        assertTrue(c.note.contains("환율"))
        val settled = gate(paper = paper(days = 30, first = "2026-10-01", orders = 40, trades = 35, pnl = "50000"))
        assertTrue(settled.getValue("paper_net_pnl").met)
    }
}
