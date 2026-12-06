package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.BreakoutKind
import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.ChartFilterRule
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.MarketSnapshot
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OpinionInput
import com.traid.trading.command.domain.vo.OpinionRule
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SymbolSnapshot
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuleEvaluatorChartFilterTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z")
    private val sym = Symbol("005930")
    private val wed = LocalDate.of(2026, 11, 18)
    private val off = RuleSet(version = "v1", primaryModel = "jev")
    private val on = off.copy(entry = off.entry.copy(chartFilter = ChartFilterRule(enabled = true)))

    private fun bd(s: String) = BigDecimal(s)

    private fun closes(lastClose: String = "105"): List<DailyClose> =
        (0 until 20).map { DailyClose(wed.minusDays((19 - it).toLong()), if (it == 19) bd(lastClose) else bd("100")) }

    private fun candles(spikes: Map<Int, Double>): List<DailyCandle> =
        (0 until 40).map { i ->
            DailyCandle(
                wed.minusDays((39 - i).toLong()),
                bd("100"),
                BigDecimal.valueOf(spikes[i] ?: 101.0),
                bd("99"),
                bd("100"),
                bd("1000"),
            )
        }

    private val resistanceAt110 = candles(mapOf(10 to 110.0, 20 to 110.3))
    private val fallingHighs = candles(mapOf(5 to 160.0, 14 to 150.0, 23 to 140.0))

    private fun snapshot(
        last: String,
        candles: List<DailyCandle>,
        closes: List<DailyClose> = closes(),
        breakoutSymbols: Set<Symbol> = emptySet(),
        opinionSymbols: Set<Symbol> = emptySet(),
    ) = MarketSnapshot(
        now,
        mapOf(sym to SymbolSnapshot(sym, Market.KR, bd(last), now.minusSeconds(10), closes, candles)),
        setOf(sym),
        bd("1400"),
        breakoutSymbols,
        opinionSymbols,
    )

    private val judgment =
        JudgmentInput("j1", sym, Market.KR, JudgmentDirection.POSITIVE, bd("0.85"), "jev", now.minusSeconds(300), false, false, false, true)

    private fun eval(
        rules: RuleSet,
        snap: MarketSnapshot,
        inputs: RuleInputs = RuleInputs(listOf(judgment)),
        portfolio: Portfolio = Portfolio(PaperBook.RULES),
    ) = RuleEvaluatorService.evaluateDetailed(rules, snap, inputs, portfolio, now)

    @Test
    fun withTheFilterOffTheOrderIsTheSameWhateverTheChartSays() {
        val plain = eval(off, snapshot("109", emptyList()))
        val crowded = eval(off, snapshot("109", resistanceAt110))
        val explicitOff =
            eval(
                off.copy(entry = off.entry.copy(chartFilter = ChartFilterRule(enabled = false, minRoomAtr = bd("5")))),
                snapshot("109", resistanceAt110),
            )
        assertEquals(1, plain.intents.size)
        assertEquals(plain.intents, crowded.intents)
        assertEquals(plain.intents, explicitOff.intents)
        assertEquals(plain.entryRejections, crowded.entryRejections)
        assertEquals(1, eval(off, snapshot("105", fallingHighs)).intents.size)
        assertTrue(
            plain.intents
                .single()
                .snapshot.values.keys
                .none { it.startsWith("chart") },
        )
    }

    @Test
    fun rejectsACandidateWithNoRoomToTheResistance() {
        val r = eval(on, snapshot("109", resistanceAt110))
        assertTrue(r.intents.isEmpty())
        assertEquals(mapOf("no_room_to_resistance" to 1), r.entryRejections)
    }

    @Test
    fun rejectsACandidateBelowAFallingTrendline() {
        val r = eval(on, snapshot("105", fallingHighs))
        assertTrue(r.intents.isEmpty())
        assertEquals(mapOf("below_falling_trendline" to 1), r.entryRejections)
        val relaxed = on.copy(entry = on.entry.copy(chartFilter = ChartFilterRule(enabled = true, rejectBelowFallingTrendline = false)))
        assertEquals(1, eval(relaxed, snapshot("105", fallingHighs)).intents.size)
    }

    @Test
    fun doesNotBuyWhenTheCandlesAreMissing() {
        val r = eval(on, snapshot("106", emptyList()))
        assertTrue(r.intents.isEmpty())
        assertEquals(mapOf("chart_unavailable" to 1), r.entryRejections)
    }

    @Test
    fun aPassingCandidateBuysTheSameQuantityAndRecordsWhatTheFilterSaw() {
        val passed = eval(on, snapshot("106", resistanceAt110)).intents.single()
        val plain = eval(off, snapshot("106", resistanceAt110)).intents.single()
        assertEquals("entry.judgment_sma", passed.ruleId)
        assertEquals(plain.quantity, passed.quantity)
        assertEquals(plain.limitPrice, passed.limitPrice)
        assertEquals(plain.notionalKrw, passed.notionalKrw)
        assertEquals(plain.snapshot.judgmentIds, passed.snapshot.judgmentIds)
        val v = passed.snapshot.values
        assertEquals("on", v["chartFilter"])
        assertEquals("110.1500", v["chartResistance"])
        assertEquals("2.0000", v["chartAtr"])
        assertEquals("2.0750", v["chartRoomAtr"])
        assertEquals("false", v["chartFallingTrendline"])
        assertEquals("1.0", v["chartMinRoomAtr"])
        assertEquals(plain.snapshot.values, v.filterKeys { !it.startsWith("chart") })
        assertNull(v[PlanKeys.EXIT_POLICY])
        assertNull(v[PlanKeys.ATR])
    }

    @Test
    fun aPassWithNoResistanceAndAnUnbrokenLineAboveIsRecorded() {
        val relaxed = on.copy(entry = on.entry.copy(chartFilter = ChartFilterRule(enabled = true, rejectBelowFallingTrendline = false)))
        val v =
            eval(relaxed, snapshot("105", fallingHighs))
                .intents
                .single()
                .snapshot.values
        assertEquals("true", v["chartFallingTrendline"])
        assertEquals("true", v["chartBelowFallingTrendline"])
        assertTrue(v.getValue("chartTrendlinePrice").startsWith("122."))
        val none =
            eval(on, snapshot("111", resistanceAt110))
                .intents
                .single()
                .snapshot.values
        assertEquals("none", none["chartResistance"])
        assertEquals("none", none["chartRoomAtr"])
    }

    @Test
    fun theFilterComesAfterTheMovingAverageCondition() {
        val r = eval(on, snapshot("109", resistanceAt110, closes = closes("99")))
        assertEquals(mapOf("not_above_sma" to 1), r.entryRejections)
    }

    @Test
    fun exitsDoNotLookAtTheFilter() {
        val position =
            Position(
                PaperBook.RULES,
                sym,
                Market.KR,
                3,
                bd("120"),
                BigDecimal.ZERO,
                Instant.parse("2026-11-17T01:00:00Z"),
                "entry.judgment_sma",
                OrderId("e1"),
            )
        val r = eval(on, snapshot("109", emptyList()), RuleInputs(emptyList()), Portfolio(PaperBook.RULES, positions = listOf(position)))
        assertEquals(listOf(RuleEvaluatorService.STOP_LOSS), r.intents.map { it.ruleId })
    }

    @Test
    fun theBreakoutPathIsNotFiltered() {
        val rules = on.copy(breakout = BreakoutRule(enabled = true))
        val hit = BreakoutHit(sym, Market.KR, "n", wed, BreakoutKind.RESISTANCE, 100.0, 2, 105.0, 2.0, 2.0, 100.0, listOf(100.0))
        val r = eval(rules, snapshot("106", emptyList(), breakoutSymbols = setOf(sym)), RuleInputs(emptyList(), breakouts = listOf(hit)))
        assertEquals(listOf("entry.breakout"), r.intents.map { it.ruleId })
        assertTrue(
            r.intents
                .single()
                .snapshot.values.keys
                .none { it.startsWith("chart") },
        )
    }

    @Test
    fun theOpinionPathIsNotFiltered() {
        val rules = on.copy(opinion = OpinionRule(enabled = true, model = "m"))
        val opinion =
            OpinionInput(
                "op1",
                sym,
                Market.KR,
                "m",
                "opinion-v2",
                OpinionAction.BUY,
                bd("0.9"),
                bd("0.6"),
                false,
                false,
                now.minusSeconds(300),
                null,
            )
        val r = eval(rules, snapshot("109", emptyList(), opinionSymbols = setOf(sym)), RuleInputs(emptyList(), opinions = listOf(opinion)))
        assertEquals(listOf("entry.opinion"), r.intents.map { it.ruleId })
    }

    @Test
    fun theFilterMakesTheJudgmentPathNeedCandles() {
        assertEquals(false, off.judgmentNeedsCandles)
        assertEquals(true, on.judgmentNeedsCandles)
        assertEquals(false, on.judgmentPlansLevels)
        assertEquals(false, on.usesLevelExits)
    }
}
