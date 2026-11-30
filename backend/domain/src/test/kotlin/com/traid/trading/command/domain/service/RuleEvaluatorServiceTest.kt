package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.ExitRules
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.LimitDecision
import com.traid.trading.command.domain.vo.MarketSnapshot
import com.traid.trading.command.domain.vo.NasdaqHalving
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.SizingOptions
import com.traid.trading.command.domain.vo.SymbolSnapshot
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.UnsettledFx
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RuleEvaluatorServiceTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z") // 목 10:00 KST
    private val sym = Symbol("005930")
    private val rules = RuleSet(version = "v1", primaryModel = "jev")

    private fun bd(s: String) = BigDecimal(s)

    /** 19개 100원 뒤에 마지막 종가가 [lastClose]인 20일 종가. */
    private fun closes(lastClose: String = "105"): List<DailyClose> {
        val days = generateSequence(LocalDate.of(2026, 11, 18)) { it.minusDays(1) }.take(20).toList().reversed()
        return days.mapIndexed { i, d -> DailyClose(d, if (i == 19) bd(lastClose) else bd("100")) }
    }

    private fun snapshot(
        last: String = "106",
        lastAt: Instant = now.minusSeconds(10),
        closes: List<DailyClose> = closes(),
        usdKrw: String = "1400",
    ) = MarketSnapshot(
        now,
        mapOf(sym to SymbolSnapshot(sym, Market.KR, bd(last), lastAt, closes)),
        setOf(sym),
        bd(usdKrw),
    )

    private fun judgment(
        id: String = "j1",
        direction: JudgmentDirection = JudgmentDirection.POSITIVE,
        p: String = "0.85",
        at: Instant = now.minusSeconds(300),
        model: String = "jev",
        withheld: Boolean = false,
        late: Boolean = false,
        backfill: Boolean = false,
        actionable: Boolean = true,
    ) = JudgmentInput(id, sym, Market.KR, direction, bd(p), model, at, withheld, late, backfill, actionable)

    private fun position(
        avg: String = "100",
        qty: Int = 3,
        openedAt: Instant = Instant.parse("2026-11-17T01:00:00Z"),
    ) = Position(sym, Market.KR, qty, bd(avg), BigDecimal.ZERO, openedAt, "entry.judgment_sma", OrderId("e1"))

    private fun eval(
        snap: MarketSnapshot = snapshot(),
        inputs: RuleInputs = RuleInputs(listOf(judgment())),
        portfolio: Portfolio = Portfolio(),
        r: RuleSet = rules,
    ) = RuleEvaluatorService.evaluate(r, snap, inputs, portfolio, now)

    // 진입

    @Test
    fun entersOnPositiveJudgmentAboveSma() {
        val intents = eval()
        assertEquals(1, intents.size)
        val i = intents.single()
        assertEquals("entry.judgment_sma", i.ruleId)
        assertEquals(Side.BUY, i.side)
        assertEquals(OrderKind.ENTRY, i.kind)
        assertEquals(2830, i.quantity) // 300000 / 106 내림
    }

    @Test
    fun entrySizeIsTargetAmountOverPrice() {
        val i = eval(snapshot(last = "10000")).single()
        assertEquals(30, i.quantity)
        assertEquals(0, bd("10000").compareTo(i.limitPrice))
        assertEquals(0, bd("300000").compareTo(i.notionalKrw!!))
    }

    @Test
    fun entryCarriesFullInputSnapshot() {
        val i = eval().single()
        assertEquals(listOf("j1"), i.snapshot.judgmentIds)
        assertEquals("0.85", i.snapshot.values["probability"])
        assertEquals("jev", i.snapshot.values["modelId"])
        assertEquals("105", i.snapshot.values["lastClose"])
        assertEquals("100.2500", i.snapshot.values["sma20"])
        assertEquals("v1", i.snapshot.values["ruleSetVersion"])
    }

    @Test
    fun noEntryBelowProbabilityThreshold() {
        assertTrue(eval(inputs = RuleInputs(listOf(judgment(p = "0.79")))).isEmpty())
        assertEquals(1, eval(inputs = RuleInputs(listOf(judgment(p = "0.80")))).size)
    }

    @Test
    fun noEntryWhenLastCloseNotAboveSma() {
        val flat = closes("100").map { it.copy(close = bd("100")) }
        assertTrue(eval(snapshot(closes = flat)).isEmpty())
        assertTrue(eval(snapshot(closes = closes("99"))).isEmpty())
    }

    @Test
    fun noEntryWithTooFewCloses() {
        assertTrue(eval(snapshot(closes = closes().takeLast(19))).isEmpty())
    }

    @Test
    fun onlyPrimaryModelCounts() {
        assertTrue(eval(inputs = RuleInputs(listOf(judgment(model = "kev")))).isEmpty())
    }

    @Test
    fun negativeAndNeutralJudgmentsDoNotEnter() {
        assertTrue(eval(inputs = RuleInputs(listOf(judgment(direction = JudgmentDirection.NEGATIVE)))).isEmpty())
        assertTrue(eval(inputs = RuleInputs(listOf(judgment(direction = JudgmentDirection.NEUTRAL)))).isEmpty())
    }

    // 시점 기준 입력

    @Test
    fun rejectsWithheldLateBackfillAndNonActionable() {
        listOf(
            judgment(withheld = true),
            judgment(late = true),
            judgment(backfill = true),
            judgment(actionable = false),
        ).forEach { assertTrue(eval(inputs = RuleInputs(listOf(it))).isEmpty(), "$it") }
    }

    @Test
    fun rejectsJudgmentFromTheFuture() {
        assertTrue(eval(inputs = RuleInputs(listOf(judgment(at = now.plusSeconds(1))))).isEmpty())
    }

    @Test
    fun staleJudgmentDoesNotFireEntry() {
        val old = judgment(at = now.minus(Duration.ofMinutes(31)))
        assertTrue(eval(inputs = RuleInputs(listOf(old))).isEmpty())
        val edge = judgment(at = now.minus(Duration.ofMinutes(30)))
        assertEquals(1, eval(inputs = RuleInputs(listOf(edge))).size)
    }

    @Test
    fun stalenessIsConfigurable() {
        val r = rules.copy(staleness = Duration.ofHours(2))
        val old = judgment(at = now.minus(Duration.ofHours(1)))
        assertEquals(1, eval(inputs = RuleInputs(listOf(old)), r = r).size)
    }

    @Test
    fun staleQuoteDoesNotFireEntry() {
        assertTrue(eval(snapshot(lastAt = now.minus(Duration.ofMinutes(31)))).isEmpty())
    }

    @Test
    fun noReEntryWithSameJudgmentOrWhileHoldingOrOpenOrder() {
        assertTrue(eval(portfolio = Portfolio(usedJudgmentIds = setOf("j1"))).isEmpty())
        assertTrue(eval(portfolio = Portfolio(positions = listOf(position()))).none { it.kind == OrderKind.ENTRY })
        assertTrue(eval(portfolio = Portfolio(openBuySymbols = setOf(sym))).isEmpty())
        assertTrue(eval(portfolio = Portfolio(unresolvedSymbols = setOf(sym))).isEmpty())
    }

    @Test
    fun onlyWatchlistSymbolsEnter() {
        val snap = snapshot().copy(entryCandidates = emptySet())
        assertTrue(eval(snap).isEmpty())
    }

    @Test
    fun picksHighestProbabilityJudgmentPerSymbol() {
        val inputs = RuleInputs(listOf(judgment("a", p = "0.82"), judgment("b", p = "0.95"), judgment("c", p = "0.9")))
        val i = eval(inputs = inputs).single()
        assertEquals(listOf("b"), i.snapshot.judgmentIds)
    }

    // 크기 조절

    @Test
    fun nasdaqHalvingIsOffByDefault() {
        val inputs = RuleInputs(listOf(judgment()), IndicatorReading(bd("-2"), now.minus(Duration.ofHours(8))))
        assertEquals(30, eval(snapshot(last = "10000"), inputs).single().quantity)
    }

    @Test
    fun nasdaqHalvingHalvesKrEntryWhenEnabled() {
        val r = rules.copy(sizing = SizingOptions(nasdaqHalving = NasdaqHalving(enabled = true)))
        val inputs = RuleInputs(listOf(judgment()), IndicatorReading(bd("-1.5"), now.minus(Duration.ofHours(8))))
        val i = eval(snapshot(last = "10000"), inputs, r = r).single()
        assertEquals(15, i.quantity)
        assertEquals("0.5", i.snapshot.values["sizingFactor"])
    }

    @Test
    fun nasdaqHalvingNeedsDropBeyondThresholdAndFreshReading() {
        val r = rules.copy(sizing = SizingOptions(nasdaqHalving = NasdaqHalving(enabled = true)))
        val mild = RuleInputs(listOf(judgment()), IndicatorReading(bd("-1"), now.minus(Duration.ofHours(8))))
        assertEquals(30, eval(snapshot(last = "10000"), mild, r = r).single().quantity)
        val stale = RuleInputs(listOf(judgment()), IndicatorReading(bd("-3"), now.minus(Duration.ofHours(19))))
        assertEquals(30, eval(snapshot(last = "10000"), stale, r = r).single().quantity)
    }

    @Test
    fun noEntryWhenTargetAmountBuysLessThanOneShare() {
        assertTrue(eval(snapshot(last = "400000")).isEmpty())
    }

    // 청산

    private fun exitFor(
        last: String,
        pos: Position = position(),
        inputs: RuleInputs = RuleInputs(emptyList()),
        r: RuleSet = rules,
    ) = eval(snapshot(last = last), inputs, Portfolio(positions = listOf(pos)), r).filter { it.kind == OrderKind.EXIT }

    @Test
    fun stopLossAtMinusFivePercent() {
        val i = exitFor("95").single()
        assertEquals(RuleEvaluatorService.STOP_LOSS, i.ruleId)
        assertEquals(Side.SELL, i.side)
        assertEquals(3, i.quantity)
        assertTrue(exitFor("95.1").isEmpty())
    }

    @Test
    fun takeProfitAtPlusTenPercent() {
        assertEquals(RuleEvaluatorService.TAKE_PROFIT, exitFor("110").single().ruleId)
        assertTrue(exitFor("109.9").isEmpty())
    }

    @Test
    fun takeProfitCanBeDisabled() {
        val r = rules.copy(exit = ExitRules(takeProfitPct = null))
        assertTrue(exitFor("120", r = r).isEmpty())
    }

    @Test
    fun negativeJudgmentExitsHeldSymbol() {
        val neg = judgment("n1", JudgmentDirection.NEGATIVE, "0.9", at = now.minusSeconds(60))
        val i = exitFor("100", inputs = RuleInputs(listOf(neg))).single()
        assertEquals(RuleEvaluatorService.NEGATIVE_JUDGMENT, i.ruleId)
        assertEquals(listOf("n1"), i.snapshot.judgmentIds)
        assertEquals("0.9", i.snapshot.values["negativeProbability"])
    }

    @Test
    fun negativeJudgmentBelowThresholdOrBeforeEntryOrWithheldDoesNothing() {
        val weak = judgment("n1", JudgmentDirection.NEGATIVE, "0.7", at = now.minusSeconds(60))
        assertTrue(exitFor("100", inputs = RuleInputs(listOf(weak))).isEmpty())
        val beforeEntry = judgment("n2", JudgmentDirection.NEGATIVE, "0.9", at = Instant.parse("2026-11-17T00:00:00Z"))
        val r = rules.copy(staleness = Duration.ofDays(5))
        assertTrue(exitFor("100", inputs = RuleInputs(listOf(beforeEntry)), r = r).isEmpty())
        val withheld = judgment("n3", JudgmentDirection.NEGATIVE, "0.9", at = now.minusSeconds(60), withheld = true)
        assertTrue(exitFor("100", inputs = RuleInputs(listOf(withheld))).isEmpty())
    }

    @Test
    fun maxHoldingDaysExit() {
        // 11-17 진입, 11-18 종가 1개 + 오늘 = 2일. 3일째까지는 안 판다.
        assertTrue(exitFor("100").isEmpty())
        val r = rules.copy(exit = ExitRules(maxHoldingTradingDays = 2))
        assertEquals(RuleEvaluatorService.MAX_HOLDING, exitFor("100", r = r).single().ruleId)
        val early = position(openedAt = Instant.parse("2026-11-19T00:10:00Z"))
        assertTrue(exitFor("100", pos = early, r = r).isEmpty())
    }

    @Test
    fun staleInputsStillAllowStopLossAndTakeProfit() {
        val stale = snapshot(last = "94", lastAt = now.minus(Duration.ofHours(3)))
        val inputs = RuleInputs(listOf(judgment(at = now.minus(Duration.ofHours(5)))))
        val out = eval(stale, inputs, Portfolio(positions = listOf(position())))
        assertEquals(listOf(RuleEvaluatorService.STOP_LOSS), out.map { it.ruleId })
    }

    @Test
    fun staleNegativeJudgmentDoesNotExit() {
        val neg = judgment("n1", JudgmentDirection.NEGATIVE, "0.95", at = now.minus(Duration.ofHours(2)))
        assertTrue(exitFor("100", inputs = RuleInputs(listOf(neg))).isEmpty())
    }

    @Test
    fun stopLossWinsPriorityAndRecordsOthers() {
        val neg = judgment("n1", JudgmentDirection.NEGATIVE, "0.9", at = now.minusSeconds(60))
        val i = exitFor("94", inputs = RuleInputs(listOf(neg))).single()
        assertEquals(RuleEvaluatorService.STOP_LOSS, i.ruleId)
        assertEquals(RuleEvaluatorService.NEGATIVE_JUDGMENT, i.snapshot.values["alsoTriggered"])
    }

    @Test
    fun exitSellLimitSitsBelowLastWithinPriceBand() {
        val i = exitFor("94").single()
        assertEquals(0, bd("93").compareTo(i.limitPrice)) // 94 * 0.995 = 93.53 -> 내림
    }

    @Test
    fun noSecondExitWhileSellOrderIsOpen() {
        val out =
            eval(snapshot(last = "90"), RuleInputs(emptyList()), Portfolio(positions = listOf(position()), openSellSymbols = setOf(sym)))
        assertTrue(out.isEmpty())
    }

    @Test
    fun exitsComeBeforeEntries() {
        val other = Symbol("000660")
        val snap =
            snapshot().let {
                it.copy(
                    symbols = it.symbols + (other to SymbolSnapshot(other, Market.KR, bd("10000"), now, closes("105"))),
                    entryCandidates = it.entryCandidates + other,
                )
            }
        val j =
            JudgmentInput(
                "j9",
                other,
                Market.KR,
                JudgmentDirection.POSITIVE,
                bd("0.9"),
                "jev",
                now.minusSeconds(5),
                false,
                false,
                false,
                true,
            )
        val out = eval(snap, RuleInputs(listOf(j)), Portfolio(positions = listOf(position(avg = "120"))))
        assertEquals(listOf(OrderKind.EXIT, OrderKind.ENTRY), out.map { it.kind })
    }

    @Test
    fun evaluationIsDeterministic() {
        assertEquals(eval(), eval())
    }

    @Test
    fun stopLossMustBeNegative() {
        val ex = runCatching { RuleSet("v", "jev", exit = ExitRules(stopLossPct = bd("0"))) }
        assertTrue(ex.isFailure)
    }

    @Test
    fun protectiveOrderPriceFollowsStopLoss() {
        assertEquals(0, bd("95").compareTo(RuleEvaluatorService.protectiveOrderPrice(rules, position())))
    }

    // --- 종목 코드 모양이 달라도 같은 종목이다 ---

    private val brkDash = Symbol("BRK-B")
    private val brkDot = Symbol("BRK.B")

    private fun usSnapshot(symbol: Symbol) =
        MarketSnapshot(
            now,
            mapOf(symbol to SymbolSnapshot(symbol, Market.US, bd("100"), now.minusSeconds(10), closes())),
            setOf(brkDot),
            bd("1400"),
        )

    private fun brkJudgment(
        direction: JudgmentDirection,
        id: String = "b1",
    ) = JudgmentInput(id, brkDot, Market.US, direction, bd("0.9"), "jev", now.minusSeconds(60), false, false, false, true)

    @Test
    fun aNegativeJudgmentWrittenBrkDotBExitsAPositionStoredAsBrkDashB() {
        val pos =
            Position(
                brkDash,
                Market.US,
                3,
                bd("100"),
                BigDecimal.ZERO,
                Instant.parse("2026-11-17T01:00:00Z"),
                "entry.judgment_sma",
                OrderId("e1"),
            )
        val out =
            RuleEvaluatorService.evaluate(
                rules,
                usSnapshot(brkDash),
                RuleInputs(listOf(brkJudgment(JudgmentDirection.NEGATIVE))),
                Portfolio(positions = listOf(pos)),
                now,
            )
        assertEquals(RuleEvaluatorService.NEGATIVE_JUDGMENT, out.single().ruleId)
    }

    @Test
    fun aPositiveJudgmentDoesNotBuyAgainWhatIsHeldUnderAnotherForm() {
        val pos =
            Position(
                brkDash,
                Market.US,
                3,
                bd("100"),
                BigDecimal.ZERO,
                Instant.parse("2026-11-19T00:00:00Z"),
                "entry.judgment_sma",
                OrderId("e1"),
            )
        val snap = usSnapshot(brkDot)
        val out =
            RuleEvaluatorService.evaluate(
                rules,
                snap,
                RuleInputs(listOf(brkJudgment(JudgmentDirection.POSITIVE))),
                Portfolio(positions = listOf(pos)),
                now,
            )
        assertTrue(out.none { it.kind == OrderKind.ENTRY })
        val openBuy =
            RuleEvaluatorService.evaluate(
                rules,
                snap,
                RuleInputs(listOf(brkJudgment(JudgmentDirection.POSITIVE))),
                Portfolio(openBuySymbols = setOf(brkDash)),
                now,
            )
        assertTrue(openBuy.none { it.kind == OrderKind.ENTRY })
        val rej =
            RuleEvaluatorService.evaluateDetailed(
                rules,
                snap,
                RuleInputs(listOf(brkJudgment(JudgmentDirection.POSITIVE))),
                Portfolio(positions = listOf(pos)),
                now,
            )
        assertEquals(1, rej.entryRejections[Rejection.ALREADY_HELD_OR_OPEN])
    }

    @Test
    fun thePerSymbolLimitSeesBothFormsAsOneHolding() {
        val pos =
            Position(
                brkDash,
                Market.US,
                3,
                bd("100"),
                BigDecimal.ZERO,
                Instant.parse("2026-11-19T00:00:00Z"),
                "entry.judgment_sma",
                OrderId("e1"),
            )
        assertEquals(1, LimitCheckService.holdingsCount(Portfolio(positions = listOf(pos), openBuySymbols = setOf(brkDot))))
        assertEquals(bd("80"), Portfolio(pendingBuyNative = mapOf(brkDash to bd("120"), brkDot to bd("80"))).pendingBuy(Market.US, brkDot))
        assertEquals(bd("120"), Portfolio(pendingBuyNative = mapOf(brkDash to bd("120"))).pendingBuy(Market.US, brkDot))
    }

    @Test
    fun anExactPositionIsFoundBeforeAnyLookalikeAndTheSellLimitUsesIt() {
        fun held(
            s: Symbol,
            q: Int,
        ) = Position(
            s,
            Market.US,
            q,
            bd("100"),
            BigDecimal.ZERO,
            Instant.parse("2026-11-19T00:00:00Z"),
            "entry.judgment_sma",
            OrderId("e-${s.value}"),
        )
        val both = Portfolio(positions = listOf(held(brkDash, 3), held(brkDot, 5)))
        assertEquals(5, both.position(Market.US, brkDot)!!.quantity)
        assertEquals(3, both.position(Market.US, brkDash)!!.quantity)
        assertEquals(2, LimitCheckService.holdingsCount(both)) // 다른 모양의 옛 행도 둘로 센다(적게 세지 않는다)
        // 정확히 같은 행이 없을 때만 같은 종목의 다른 모양으로 내려간다.
        assertEquals(3, Portfolio(positions = listOf(held(brkDash, 3))).position(Market.US, brkDot)!!.quantity)
        // 매도 수량 한도도 정확한 행으로 본다: BRK.B 5주를 파는 주문은 BRK-B 3주 때문에 거절되지 않는다.
        val sell =
            OrderIntent(
                RuleEvaluatorService.NEGATIVE_JUDGMENT,
                OrderKind.EXIT,
                brkDot,
                Market.US,
                Side.SELL,
                5,
                bd("100"),
                bd("100"),
                bd("700000"),
                InputSnapshot(now, mapOf("k" to "v")),
            )
        val ledger = DailyLedger(TradingDayService.of(now))
        val ok = LimitCheckService.check(sell, both, ledger, TradingLimits(), bd("1400"), UnsettledFx.NONE)
        assertTrue(ok is LimitDecision.Approved, ok.toString())
    }

    @Test
    fun sameUsesOnlyTheRulesOfTheGivenMarket() {
        assertTrue(Symbol.same(Market.KR, Symbol("5930"), Symbol("005930")))
        assertTrue(Symbol.same(Market.KR, Symbol("A005930"), Symbol("005930")))
        assertTrue(Symbol.same(Market.US, Symbol("BRK-B"), Symbol("BRK.B")))
        assertTrue(Symbol.same(Market.US, Symbol("brkb".replace("brkb", "BRKb")), Symbol("BRKB")))
        // 미국에는 0 채움도 접두어 떼기도 없다.
        assertTrue(!Symbol.same(Market.US, Symbol("5930"), Symbol("005930")))
        assertTrue(!Symbol.same(Market.US, Symbol("A005930"), Symbol("005930")))
        // 국내에는 점 바꾸기가 없다.
        assertTrue(!Symbol.same(Market.KR, Symbol("BRK-B"), Symbol("BRK.B")))
    }
}
