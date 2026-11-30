package com.traid.evaluation.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.evaluation.command.domain.entity.ChartOutcome
import com.traid.evaluation.command.domain.repository.ChartOutcomeRepository
import com.traid.judgment.query.ChartJudgmentQuery
import com.traid.judgment.query.ChartJudgmentView
import com.traid.market.query.DailyBarView
import com.traid.market.query.MarketQuery
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EvaluateChartJudgmentsServiceTest {
    private val sym = Symbol("005930")
    private val clock = Clock.fixed(Instant.parse("2026-11-10T09:00:00Z"), ZoneOffset.UTC)

    private class MemoryOutcomes : ChartOutcomeRepository {
        val rows = mutableMapOf<UUID, ChartOutcome>()

        override fun save(outcome: ChartOutcome) {
            rows.putIfAbsent(outcome.judgmentId, outcome)
        }

        override fun evaluatedIds(ids: Collection<UUID>) = ids.filter { it in rows }.toSet()
    }

    private fun bar(
        date: String,
        close: String,
    ) = DailyBarView(LocalDate.parse(date), BigDecimal(close), BigDecimal(close), BigDecimal(close), BigDecimal(close), BigDecimal.ONE)

    // 기준 봉 11-02(월). 5번째 거래일 뒤는 11-09(월)이다.
    private fun stockBars(end: String) =
        listOf(
            bar("2026-11-02", "100"),
            bar("2026-11-03", "101"),
            bar("2026-11-04", "102"),
            bar("2026-11-05", "103"),
            bar("2026-11-06", "104"),
            bar("2026-11-09", end),
        )

    private fun benchBars(end: String) = listOf(bar("2026-11-02", "1000"), bar("2026-11-06", "1005"), bar("2026-11-09", end))

    private fun view(
        direction: String,
        withheld: Boolean = false,
        asOf: String = "2026-11-02",
    ) = ChartJudgmentView(
        UUID.randomUUID(),
        sym,
        Market.KR,
        "KOSPI",
        LocalDate.parse(asOf),
        "ollama:test",
        "chart-v1",
        direction,
        BigDecimal("0.7"),
        withheld,
        emptyList(),
        null,
        Instant.parse("2026-11-02T09:00:00Z"),
    )

    private fun run(
        j: ChartJudgmentView,
        stock: List<DailyBarView>,
        bench: List<DailyBarView>,
    ): ChartOutcome? {
        val judgments = mockk<ChartJudgmentQuery>()
        every { judgments.since(any()) } returns listOf(j)
        val market = mockk<MarketQuery>()
        every { market.dailyBars(sym, Market.KR, any(), any()) } returns stock
        every { market.benchmarkDailyBars(Market.KR, any(), any(), any()) } returns bench
        val outcomes = MemoryOutcomes()
        EvaluateChartJudgmentsService(judgments, market, outcomes, Duration.ofDays(60), clock).evaluatePending()
        return outcomes.rows[j.id]
    }

    @Test
    fun upIsHitWhenExcessBeatsBand() {
        // 종목 +6%, 벤치마크 +2% => 초과 +4%
        val o = run(view("UP"), stockBars("106"), benchBars("1020"))!!
        assertEquals(LocalDate.parse("2026-11-09"), o.endBar)
        assertEquals(0, BigDecimal("0.04").compareTo(o.excess5d))
        assertTrue(o.hit)
    }

    @Test
    fun downIsMissWhenExcessIsPositive() {
        assertFalse(run(view("DOWN"), stockBars("106"), benchBars("1020"))!!.hit)
    }

    @Test
    fun downIsHitWhenStockLagsBenchmark() {
        // 종목 -3%, 벤치마크 +2% => 초과 -5%
        assertTrue(run(view("DOWN"), stockBars("97"), benchBars("1020"))!!.hit)
    }

    @Test
    fun neutralIsHitInsideBandAndMissOutside() {
        // 종목 +1.5%, 벤치마크 +1% => 초과 +0.5%
        assertTrue(run(view("NEUTRAL"), stockBars("101.5"), benchBars("1010"))!!.hit)
        assertFalse(run(view("NEUTRAL"), stockBars("106"), benchBars("1020"))!!.hit)
    }

    @Test
    fun upIsMissInsideTheBand() {
        // 초과 +0.5%는 상승으로 치지 않는다.
        assertFalse(run(view("UP"), stockBars("101.5"), benchBars("1010"))!!.hit)
    }

    @Test
    fun withheldIsStillScoredAndFlagged() {
        val o = run(view("UP", withheld = true), stockBars("106"), benchBars("1020"))!!
        assertTrue(o.withheld)
        assertTrue(o.hit)
    }

    @Test
    fun waitsUntilTheFifthBarExists() {
        assertNull(run(view("UP"), stockBars("106").dropLast(1), benchBars("1020")))
    }

    @Test
    fun evaluatesEachJudgmentOnlyOnce() {
        val j = view("UP")
        val judgments = mockk<ChartJudgmentQuery>()
        every { judgments.since(any()) } returns listOf(j)
        val market = mockk<MarketQuery>()
        every { market.dailyBars(sym, Market.KR, any(), any()) } returns stockBars("106")
        every { market.benchmarkDailyBars(Market.KR, any(), any(), any()) } returns benchBars("1020")
        val outcomes = MemoryOutcomes()
        val svc = EvaluateChartJudgmentsService(judgments, market, outcomes, Duration.ofDays(60), clock)
        assertEquals(1, svc.evaluatePending().saved)
        assertEquals(0, svc.evaluatePending().saved)
    }
}
