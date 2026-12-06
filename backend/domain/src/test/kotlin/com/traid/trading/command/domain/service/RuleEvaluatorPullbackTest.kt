package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.BreakoutKind
import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.EntrySelection
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.MarketSnapshot
import com.traid.trading.command.domain.vo.MarketTrendDecision
import com.traid.trading.command.domain.vo.MarketTrendGate
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.PullbackHit
import com.traid.trading.command.domain.vo.PullbackRule
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.ReboundRule
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.SymbolSnapshot
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RuleEvaluatorPullbackTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z")
    private val sym = Symbol("005930")
    private val held = Symbol("000660")
    private val wed = LocalDate.of(2026, 11, 18)
    private val limits = TradingLimits()
    private val rules =
        RuleSet(
            version = "v1",
            primaryModel = "jev",
            entry = EntryRule(enabled = false),
            pullback = PullbackRule(enabled = true),
        )

    private fun bd(s: String) = BigDecimal(s)

    private fun pullback(levels: List<Double> = listOf(7000.0, 8500.0)) =
        PullbackHit(
            symbol = sym,
            market = Market.KR,
            name = "삼성전자",
            barDate = wed,
            close = 7300.0,
            atr = 200.0,
            trendSma = 6500.0,
            pullbackSma = 7100.0,
            resumeSma = 7200.0,
            peakClose = 7800.0,
            pullbackLowClose = 7100.0,
            pullbackLow = 7000.0,
            levels = levels,
        )

    private val breakout =
        BreakoutHit(sym, Market.KR, "삼성전자", wed, BreakoutKind.RESISTANCE, 7200.0, 2, 7300.0, 200.0, 2.0, 7000.0, listOf(7000.0, 8500.0))

    private val rebound = ReboundHit(sym, Market.KR, "삼성전자", wed, 7300.0, 200.0, 7100.0, 9000.0, 6800.0, 6900.0, listOf(8500.0))

    private fun snapshot(
        last: String = "7300",
        heldPrice: String? = null,
    ) = MarketSnapshot(
        now,
        buildMap {
            put(sym, SymbolSnapshot(sym, Market.KR, bd(last), now.minusSeconds(10), emptyList()))
            if (heldPrice != null) put(held, SymbolSnapshot(held, Market.KR, bd(heldPrice), now.minusSeconds(10), emptyList()))
        },
        setOf(sym),
        bd("1400"),
        breakoutSymbols = setOf(sym),
    )

    private fun eval(
        r: RuleSet = rules,
        snap: MarketSnapshot = snapshot(),
        inputs: RuleInputs = RuleInputs(emptyList(), pullbacks = listOf(pullback())),
        portfolio: Portfolio = Portfolio(PaperBook.RULES),
    ) = RuleEvaluatorService.evaluateDetailed(r, snap, inputs, portfolio, now, limits)

    @Test
    fun aPullbackHitBecomesAnEntryWithAStopBelowThePullbackLowAndTheNextResistanceAsTarget() {
        val i = eval().intents.single()
        assertEquals("entry.pullback", i.ruleId)
        assertEquals(OrderKind.ENTRY, i.kind)
        assertEquals(Side.BUY, i.side)
        val v = i.snapshot.values
        assertEquals("pullback", v[PlanKeys.PATH])
        assertEquals("pullback:005930:2026-11-18", v[PlanKeys.HIT_ID])
        assertEquals("LEVEL", v[PlanKeys.EXIT_POLICY])
        assertEquals("6900", v[PlanKeys.STOP_PRICE])
        assertEquals("7000", v["support"])
        assertEquals("8500", v[PlanKeys.TARGET_PRICE])
        assertEquals("10", v[PlanKeys.MAX_HOLDING])
        assertEquals("7000.0000", v["pullbackLow"])
        assertEquals("6500.0000", v["sma60"])
        assertTrue(i.quantity >= 1)
        assertTrue(i.snapshot.judgmentIds.isEmpty())
    }

    @Test
    fun aSwitchedOffPathIgnoresTheHits() {
        val r = eval(rules.copy(pullback = PullbackRule(enabled = false)))
        assertTrue(r.intents.isEmpty())
        assertTrue(r.pullbackRejections.isEmpty())
    }

    @Test
    fun aPriceAtOrBelowThePullbackLowOrWithoutRoomIsNotBought() {
        assertEquals(mapOf(Rejection.BELOW_PULLBACK_LOW to 1), eval(snap = snapshot("7000")).pullbackRejections)
        val tight = eval(inputs = RuleInputs(emptyList(), pullbacks = listOf(pullback(levels = listOf(7500.0)))))
        assertTrue(tight.intents.isEmpty())
        assertEquals(mapOf(Rejection.NO_ROOM to 1), tight.pullbackRejections)
    }

    @Test
    fun theSameHitIsNotBoughtTwice() {
        val used = eval(portfolio = Portfolio(PaperBook.RULES, usedBreakoutHitIds = setOf("pullback:005930:2026-11-18")))
        assertEquals(mapOf("pullback_already_used" to 1), used.pullbackRejections)
    }

    @Test
    fun onTheSameDayBreakoutComesFirstThenPullbackThenRebound() {
        val all =
            rules.copy(
                breakout = BreakoutRule(enabled = true),
                rebound = ReboundRule(enabled = true),
            )
        val inputs = RuleInputs(emptyList(), breakouts = listOf(breakout), rebounds = listOf(rebound), pullbacks = listOf(pullback()))
        val r = eval(all, inputs = inputs)
        assertEquals(listOf("entry.breakout"), r.intents.map { it.ruleId })
        assertEquals(mapOf(Rejection.TAKEN_BY_EARLIER_PATH to 1), r.pullbackRejections)
        assertEquals(mapOf(Rejection.TAKEN_BY_EARLIER_PATH to 1), r.reboundRejections)

        val noBreakout = eval(all, inputs = inputs.copy(breakouts = emptyList()))
        assertEquals(listOf("entry.pullback"), noBreakout.intents.map { it.ruleId })
        assertEquals(mapOf("taken_by_other_path" to 1), noBreakout.reboundRejections)
    }

    @Test
    fun inTheCandidateSelectionAPullbackOnASymbolTheBreakoutPickedIsTakenByTheEarlierPath() {
        val all = rules.copy(breakout = BreakoutRule(enabled = true))
        val members =
            IndexMembership(
                listOf(
                    IndexMemberSet(
                        "KOSPI200",
                        Market.KR,
                        now.minusSeconds(86_400),
                        null,
                        listOf(
                            IndexMember("KOSPI200", Market.KR, sym, "삼성전자", 20.0),
                            IndexMember("KOSPI200", Market.KR, held, "SK하이닉스", 10.0),
                        ),
                    ),
                ),
            )
        val empty = EntrySelection(emptyList(), emptyList(), emptyList(), 0, 0, emptyMap())
        val withBreakout = CandidateSelectorService.addBreakouts(all, empty, listOf(breakout), members, now)
        val other = pullback().copy(symbol = held, name = "SK하이닉스")
        val sel = CandidateSelectorService.addPullbacks(all, withBreakout, listOf(pullback(), other), members, now)
        assertEquals(listOf(sym), sel.breakouts.map { it.symbol })
        assertEquals(listOf(held), sel.pullbacks.map { it.symbol })
        assertEquals(mapOf(Rejection.TAKEN_BY_EARLIER_PATH to 1), sel.pullbackRejections)
        assertEquals(listOf(sym, held), sel.candidates.map { it.symbol }, "one candidate per symbol")
    }

    @Test
    fun theMarketTrendGateBlocksEntriesOnlyWhenTheIndexIsNotAboveItsAverage() {
        val gated = rules.copy(marketTrendGate = MarketTrendGate(enabled = true))
        val up = MarketTrendDecision(true, null, wed, bd("2600"), bd("2500"))
        val down = MarketTrendDecision(false, Rejection.MARKET_TREND_DOWN, wed, bd("2400"), bd("2500"))
        val base = RuleInputs(emptyList(), pullbacks = listOf(pullback()))

        assertEquals(1, eval(gated, inputs = base.copy(marketTrend = mapOf(Market.KR to up))).intents.size)
        val blocked = eval(gated, inputs = base.copy(marketTrend = mapOf(Market.KR to down)))
        assertTrue(blocked.intents.isEmpty())
        assertEquals(mapOf("market_trend_down" to 1), blocked.pullbackRejections)
        val unknown = eval(gated, inputs = base.copy(marketTrend = mapOf(Market.US to up)))
        assertTrue(unknown.intents.isEmpty(), "no decision for the market means no buy")
        assertEquals(mapOf("market_trend_unknown" to 1), unknown.pullbackRejections)
        assertEquals(1, eval(rules, inputs = base.copy(marketTrend = mapOf(Market.KR to down))).intents.size, "the gate is off by default")
    }

    @Test
    fun anEntryTheTrendGateLetsThroughRecordsTheIndexDateCloseAndAverage() {
        val up = MarketTrendDecision(true, null, wed, bd("2600"), bd("2512.345"))
        val gated =
            rules.copy(breakout = BreakoutRule(enabled = true), marketTrendGate = MarketTrendGate(enabled = true))
        val trend = mapOf(Market.KR to up)
        val expected =
            mapOf(
                "marketTrendOpen" to "true",
                "marketTrendBarDate" to "2026-11-18",
                "marketTrendIndexClose" to "2600",
                "marketTrendSma" to "2512.345",
                "marketTrendSmaDays" to "60",
            )

        val pullbackEntry =
            eval(
                gated,
                inputs = RuleInputs(emptyList(), pullbacks = listOf(pullback()), marketTrend = trend),
            ).intents.single()
        assertEquals("entry.pullback", pullbackEntry.ruleId)
        assertEquals(expected, pullbackEntry.snapshot.values.filterKeys { it.startsWith("marketTrend") })

        val breakoutEntry =
            eval(
                gated,
                inputs = RuleInputs(emptyList(), breakouts = listOf(breakout), marketTrend = trend),
            ).intents.single()
        assertEquals("entry.breakout", breakoutEntry.ruleId)
        assertEquals(expected, breakoutEntry.snapshot.values.filterKeys { it.startsWith("marketTrend") })

        val ungated = eval(rules, inputs = RuleInputs(emptyList(), pullbacks = listOf(pullback()), marketTrend = trend)).intents.single()
        assertTrue(
            ungated.snapshot.values.keys
                .none { it.startsWith("marketTrend") },
            "nothing is recorded while the gate is off",
        )
    }

    @Test
    fun theMarketTrendGateDoesNotTouchExits() {
        val gated = rules.copy(marketTrendGate = MarketTrendGate(enabled = true))
        val position =
            Position(
                PaperBook.RULES,
                symbol = held,
                market = Market.KR,
                quantity = 10,
                avgCost = bd("10000"),
                entryFee = BigDecimal.ZERO,
                openedAt = now.minusSeconds(86_400),
                entryRuleId = "entry.breakout",
                entryOrderId = OrderId("o-1"),
            )
        val r =
            eval(
                gated,
                snap = snapshot(heldPrice = "9000"),
                inputs = RuleInputs(emptyList(), pullbacks = listOf(pullback())),
                portfolio = Portfolio(PaperBook.RULES, positions = listOf(position)),
            )
        assertTrue(r.intents.none { it.kind == OrderKind.ENTRY }, "the closed gate blocks the entry")
        assertTrue(r.intents.any { it.kind == OrderKind.EXIT && it.symbol == held }, "the stop-loss exit still fires: ${r.intents}")
    }

    @Test
    fun theEngineRulesFileMaySwitchThePullbackPathAndTheMarketTrendGateOnButNotTheRebound() {
        val live =
            RuleSet(
                version = "v",
                primaryModel = "jev",
                pullback = PullbackRule(enabled = true),
                marketTrendGate = MarketTrendGate(enabled = true),
            )
        assertTrue(RuleSetValidatorService.problems(live, limits).isEmpty(), "${RuleSetValidatorService.problems(live, limits)}")
        val rebound = RuleSet(version = "v", primaryModel = "jev", rebound = ReboundRule(enabled = true))
        assertTrue(RuleSetValidatorService.problems(rebound, limits).any { "rebound.enabled is backtest-only" in it })
        assertTrue(RuleSetValidatorService.problems(rebound, limits, backtestVariant = true).isEmpty())
    }

    @Test
    fun thePullbackPathNeedsIndexMembersAndItsOwnRuleId() {
        val watchlist = rules.copy(scope = TradingScope.WATCHLIST)
        assertTrue(
            RuleSetValidatorService.problems(watchlist, limits, backtestVariant = true).any { "pullback.enabled requires scope" in it },
        )
        val clash = RuleSet(version = "v", primaryModel = "m", pullback = PullbackRule(id = "entry.rebound"))
        assertTrue(RuleSetValidatorService.problems(clash, limits).any { "entry.rebound" in it && "more than once" in it })
    }
}
