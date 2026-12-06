package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.BreakoutKind
import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.EntryNewsGate
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.MarketSnapshot
import com.traid.trading.command.domain.vo.MarketTrendDecision
import com.traid.trading.command.domain.vo.MarketTrendGate
import com.traid.trading.command.domain.vo.NewsGateBlockedCandidate
import com.traid.trading.command.domain.vo.NewsGateInputs
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OpinionInput
import com.traid.trading.command.domain.vo.OpinionRule
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.PullbackHit
import com.traid.trading.command.domain.vo.PullbackRule
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SymbolSnapshot
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-0035 3단계, 설계 4·6절. 고정 입력으로 뉴스 관문의 통과와 각 거절 사유, 거르는 조건을 본다. */
class RuleEvaluatorNewsGateTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z")
    private val sym = Symbol("005930")
    private val held = Symbol("000660")
    private val wed = LocalDate.of(2026, 11, 18)
    private val limits = TradingLimits()
    private val opinionModel = "ollama:qwen3:30b"
    private val gateOn =
        RuleSet(
            version = "v-gate",
            primaryModel = "jev",
            entry = EntryRule(enabled = false),
            breakout = BreakoutRule(enabled = true),
            pullback = PullbackRule(enabled = true),
            opinion = OpinionRule(model = opinionModel, promptVersion = "opinion-v3"),
            entryNewsGate = EntryNewsGate(enabled = true),
        )

    private fun bd(s: String) = BigDecimal(s)

    private fun judgment(
        id: String = "j-neg",
        direction: JudgmentDirection = JudgmentDirection.NEGATIVE,
        p: String = "0.85",
        model: String = "jev",
        at: Instant = now.minus(Duration.ofHours(3)),
        withheld: Boolean = false,
        late: Boolean = false,
        backfill: Boolean = false,
        actionable: Boolean = true,
        symbol: Symbol = sym,
        market: Market = Market.KR,
    ) = JudgmentInput(id, symbol, market, direction, bd(p), model, at, withheld, late, backfill, actionable)

    private fun opinion(
        id: String = "op-sell",
        action: OpinionAction = OpinionAction.SELL,
        p: String = "0.85",
        model: String = opinionModel,
        prompt: String = "opinion-v3",
        at: Instant = now.minus(Duration.ofHours(2)),
        withheld: Boolean = false,
        late: Boolean = false,
        symbol: Symbol = sym,
    ) = OpinionInput(id, symbol, Market.KR, model, prompt, action, bd(p), bd("0.6"), withheld, late, at, "cluster-1")

    private fun gate(
        judgments: List<JudgmentInput> = emptyList(),
        opinions: List<OpinionInput> = emptyList(),
        rules: RuleSet = gateOn,
    ) = RuleEvaluatorService.newsGate(rules, NewsGateInputs(judgments, opinions), Market.KR, sym, now)

    private val pullback =
        PullbackHit(sym, Market.KR, "삼성전자", wed, 7300.0, 200.0, 6500.0, 7100.0, 7200.0, 7800.0, 7100.0, 7000.0, listOf(7000.0, 8500.0))

    private val breakout =
        BreakoutHit(sym, Market.KR, "삼성전자", wed, BreakoutKind.RESISTANCE, 7200.0, 2, 7300.0, 200.0, 2.0, 7000.0, listOf(7000.0, 8500.0))

    private fun snapshot(heldPrice: String? = null) =
        MarketSnapshot(
            now,
            buildMap {
                put(sym, SymbolSnapshot(sym, Market.KR, bd("7300"), now.minusSeconds(10), emptyList()))
                if (heldPrice != null) put(held, SymbolSnapshot(held, Market.KR, bd(heldPrice), now.minusSeconds(10), emptyList()))
            },
            setOf(sym),
            bd("1400"),
            breakoutSymbols = setOf(sym),
        )

    private fun eval(
        rules: RuleSet = gateOn,
        inputs: RuleInputs,
        snap: MarketSnapshot = snapshot(),
        portfolio: Portfolio = Portfolio(PaperBook.RULES),
    ) = RuleEvaluatorService.evaluateDetailed(rules, snap, inputs, portfolio, now, limits)

    @Test
    fun withNothingAgainstTheSymbolTheGatePasses() {
        val d = gate(judgments = listOf(judgment(direction = JudgmentDirection.POSITIVE, p = "0.95")))
        assertNull(d.reason)
        assertNull(d.evidence)
        assertEquals(listOf("j-neg"), d.judgmentIds, "the gate keeps the ids it looked at")
    }

    @Test
    fun aConfidentNegativeJudgmentOfThePrimaryJudgeBlocksWithNewsNegative() {
        val d = gate(judgments = listOf(judgment(p = "0.8")))
        assertEquals("news_negative", d.reason)
        assertEquals(Rejection.NEWS_NEGATIVE, d.reason)
        val e = d.evidence!!
        assertEquals("j-neg", e.id)
        assertEquals("jev", e.modelId)
        assertNull(e.promptVersion, "trading_judgment_v has no prompt version")
        assertEquals(0, bd("0.8").compareTo(e.probability))
        assertEquals(now.minus(Duration.ofHours(3)), e.decidedAt)
    }

    @Test
    fun aConfidentSellOpinionOfTheFixedModelAndPromptBlocksWithOpinionSell() {
        val d = gate(opinions = listOf(opinion(p = "0.8")))
        assertEquals("opinion_sell", d.reason)
        assertEquals(Rejection.OPINION_SELL, d.reason)
        val e = d.evidence!!
        assertEquals("op-sell", e.id)
        assertEquals(opinionModel, e.modelId)
        assertEquals("opinion-v3", e.promptVersion)
    }

    @Test
    fun whenBothAreThereTheJudgmentIsTheReasonAndTheStrongestOneIsKept() {
        val d =
            gate(
                judgments = listOf(judgment("j-a", p = "0.82"), judgment("j-b", p = "0.91")),
                opinions = listOf(opinion()),
            )
        assertEquals(Rejection.NEWS_NEGATIVE, d.reason)
        assertEquals("j-b", d.evidence!!.id)
    }

    @Test
    fun heldLateAndRetroactiveJudgmentsDoNotBlock() {
        assertNull(gate(judgments = listOf(judgment(withheld = true))).reason, "판단 보류")
        assertNull(gate(judgments = listOf(judgment(late = true))).reason, "늦음")
        assertNull(gate(judgments = listOf(judgment(backfill = true))).reason, "소급")
    }

    @Test
    fun onlyThePrimaryJudgeCounts() {
        assertNull(gate(judgments = listOf(judgment(model = "kev"))).reason)
        assertTrue(gate(judgments = listOf(judgment(model = "kev"))).judgmentIds.isEmpty())
    }

    @Test
    fun aJudgmentJudgedAfterTheReferencePriceTimeStillBlocks() {
        assertEquals(Rejection.NEWS_NEGATIVE, gate(judgments = listOf(judgment(actionable = false))).reason)
    }

    @Test
    fun belowTheMinimumProbabilityNothingBlocks() {
        assertNull(gate(judgments = listOf(judgment(p = "0.79"))).reason)
        assertNull(gate(opinions = listOf(opinion(p = "0.79"))).reason)
    }

    @Test
    fun onlyTheWindowBeforeTheCycleCounts() {
        assertEquals(Rejection.NEWS_NEGATIVE, gate(judgments = listOf(judgment(at = now.minus(Duration.ofHours(24))))).reason)
        assertNull(gate(judgments = listOf(judgment(at = now.minus(Duration.ofHours(24)).minusSeconds(1)))).reason, "older than 24h")
        assertNull(gate(opinions = listOf(opinion(at = now.minus(Duration.ofHours(25))))).reason, "older than 24h")
        assertNull(gate(judgments = listOf(judgment(at = now.plusSeconds(1)))).reason, "decided after the cycle")
        val narrow = gateOn.copy(entryNewsGate = EntryNewsGate(enabled = true, windowHours = 2))
        assertNull(gate(judgments = listOf(judgment()), rules = narrow).reason, "the window comes from the rules")
    }

    @Test
    fun otherModelsPromptsActionsAndFlaggedOpinionsDoNotBlock() {
        assertNull(gate(opinions = listOf(opinion(model = "ollama:other"))).reason)
        assertNull(gate(opinions = listOf(opinion(prompt = "opinion-v2"))).reason)
        assertNull(gate(opinions = listOf(opinion(action = OpinionAction.HOLD, p = "0.95"))).reason)
        assertNull(gate(opinions = listOf(opinion(action = OpinionAction.BUY, p = "0.95"))).reason)
        assertNull(gate(opinions = listOf(opinion(withheld = true))).reason)
        assertNull(gate(opinions = listOf(opinion(late = true))).reason)
    }

    @Test
    fun anotherSymbolsNewsDoesNotBlock() {
        assertNull(gate(judgments = listOf(judgment(symbol = held)), opinions = listOf(opinion(symbol = held))).reason)
        assertNull(gate(judgments = listOf(judgment(market = Market.US))).reason)
    }

    @Test
    fun theMinimumProbabilitiesComeFromTheRules() {
        val strict = gateOn.copy(entryNewsGate = EntryNewsGate(enabled = true, negativeJudgmentMinProbability = bd("0.9")))
        assertNull(gate(judgments = listOf(judgment(p = "0.85")), rules = strict).reason)
        assertEquals(Rejection.OPINION_SELL, gate(opinions = listOf(opinion(p = "0.85")), rules = strict).reason)
    }

    @Test
    fun unreadableInputsCloseTheGate() {
        val d = RuleEvaluatorService.newsGate(gateOn, null, Market.KR, sym, now)
        assertEquals(Rejection.NEWS_GATE_UNKNOWN, d.reason)
        assertNull(d.evidence)
        val r = eval(inputs = RuleInputs(emptyList(), pullbacks = listOf(pullback)))
        assertTrue(r.intents.isEmpty(), "no news inputs means no buy")
        assertEquals(mapOf("news_gate_unknown" to 1), r.pullbackRejections)
        assertTrue(r.newsGateBlocks.isEmpty(), "only news_negative and opinion_sell blocks are recorded")
    }

    @Test
    fun theGateRemovesTheBlockedEntryAndReturnsItAsABlockedCandidate() {
        val news = NewsGateInputs(listOf(judgment()), emptyList())
        val r = eval(inputs = RuleInputs(emptyList(), pullbacks = listOf(pullback), newsGate = news))
        assertTrue(r.intents.isEmpty())
        assertEquals(mapOf("news_negative" to 1), r.pullbackRejections)
        val block = r.newsGateBlocks.single()
        assertEquals(now, block.at)
        assertEquals(Rejection.NEWS_NEGATIVE, block.reason)
        assertEquals("j-neg", block.evidence.id)
        assertEquals("v-gate", block.rulesVersion)
        assertEquals("entry.pullback", block.intent.ruleId)
        assertEquals(OrderKind.ENTRY, block.intent.kind)
        assertEquals("pullback:005930:2026-11-18", block.intent.snapshot.values["hitId"])
        assertEquals("6900", block.intent.snapshot.values["stopPrice"], "the plan is kept so the block can be scored later")

        val sell =
            eval(inputs = RuleInputs(emptyList(), breakouts = listOf(breakout), newsGate = NewsGateInputs(emptyList(), listOf(opinion()))))
        assertTrue(sell.intents.isEmpty())
        assertEquals(mapOf("opinion_sell" to 1), sell.breakoutRejections)
        assertEquals(
            "op-sell",
            sell.newsGateBlocks
                .single()
                .evidence.id,
        )
    }

    @Test
    fun anEntryTheNewsGateLetsThroughRecordsWhatTheGateLookedAt() {
        val news =
            NewsGateInputs(
                listOf(
                    judgment("j-weak", p = "0.7"),
                    judgment("j-pos", direction = JudgmentDirection.POSITIVE),
                    judgment("j-held", withheld = true),
                ),
                listOf(opinion("op-hold", action = OpinionAction.HOLD)),
            )
        val entry = eval(inputs = RuleInputs(emptyList(), pullbacks = listOf(pullback), newsGate = news)).intents.single()
        val v = entry.snapshot.values
        assertEquals("j-weak,j-pos", v["newsGateJudgmentIds"])
        assertEquals("op-hold", v["newsGateOpinionIds"])
        assertEquals("24", v["newsGateWindowHours"])
        assertEquals("0.8", v["newsGateNegativeMinProbability"])
        assertEquals("0.8", v["newsGateOpinionSellMinProbability"])
        assertTrue(entry.snapshot.judgmentIds.isEmpty(), "the ids the gate saw do not mark judgments as used by the judgment path")
        assertTrue(entry.snapshot.agentMessageIds.isEmpty())
    }

    @Test
    fun withoutTheSectionTheGateIsOffAndTheOldBehaviorStays() {
        assertEquals(EntryNewsGate(), RuleSet(version = "v", primaryModel = "jev").entryNewsGate)
        assertEquals(false, EntryNewsGate().enabled)
        val off = gateOn.copy(entryNewsGate = EntryNewsGate())
        val news = NewsGateInputs(listOf(judgment(p = "0.99")), listOf(opinion(p = "0.99")))
        val withNews = eval(off, RuleInputs(emptyList(), pullbacks = listOf(pullback), newsGate = news))
        val without = eval(off, RuleInputs(emptyList(), pullbacks = listOf(pullback)))
        assertEquals(without.intents, withNews.intents, "news inputs change nothing while the gate is off")
        assertEquals(1, without.intents.size)
        assertTrue(
            without.intents
                .single()
                .snapshot.values.keys
                .none { it.startsWith("newsGate") },
        )
        assertTrue(withNews.newsGateBlocks.isEmpty())
    }

    @Test
    fun theNewsGateRunsAfterTheTrendGate() {
        val both = gateOn.copy(marketTrendGate = MarketTrendGate(enabled = true))
        val down = MarketTrendDecision(false, Rejection.MARKET_TREND_DOWN, wed, bd("2400"), bd("2500"))
        val news = NewsGateInputs(listOf(judgment()), emptyList())
        val r = eval(both, RuleInputs(emptyList(), pullbacks = listOf(pullback), marketTrend = mapOf(Market.KR to down), newsGate = news))
        assertEquals(mapOf("market_trend_down" to 1), r.pullbackRejections)
        assertTrue(r.newsGateBlocks.isEmpty(), "a candidate the trend gate already stopped is not a news-gate block")
    }

    @Test
    fun theNewsGateDoesNotTouchExitsOrProtectiveOrders() {
        val position =
            Position(
                PaperBook.RULES,
                symbol = held,
                market = Market.KR,
                quantity = 10,
                avgCost = bd("10000"),
                entryFee = BigDecimal.ZERO,
                openedAt = now.minus(Duration.ofDays(1)),
                entryRuleId = "entry.breakout",
                entryOrderId = OrderId("o-1"),
            )
        val againstBoth =
            NewsGateInputs(
                listOf(judgment(), judgment("j-held-sym", symbol = held)),
                listOf(opinion(), opinion("op-held-sym", symbol = held)),
            )
        val r =
            eval(
                inputs = RuleInputs(emptyList(), pullbacks = listOf(pullback), newsGate = againstBoth),
                snap = snapshot(heldPrice = "9000"),
                portfolio = Portfolio(PaperBook.RULES, positions = listOf(position)),
            )
        assertTrue(r.intents.none { it.kind == OrderKind.ENTRY }, "the gate blocks the entry")
        val exit = r.intents.single { it.kind == OrderKind.EXIT }
        assertEquals(held, exit.symbol)
        assertEquals(RuleEvaluatorService.STOP_LOSS, exit.ruleId, "the price exit still fires and the news exits stay off")
        val protective = RuleEvaluatorService.protectiveOrder(gateOn, position, bd("9000"), bd("1"), now)
        assertEquals(
            protective,
            RuleEvaluatorService.protectiveOrder(gateOn.copy(entryNewsGate = EntryNewsGate()), position, bd("9000"), bd("1"), now),
        )
    }

    @Test
    fun aSwitchedOnGateNeedsTheFixedOpinionModelAndSaneValues() {
        assertTrue(RuleSetValidatorService.problems(gateOn, limits).isEmpty(), "${RuleSetValidatorService.problems(gateOn, limits)}")
        val noModel = gateOn.copy(opinion = OpinionRule(model = ""))
        assertTrue(RuleSetValidatorService.problems(noModel, limits).any { "entryNewsGate.enabled requires opinion.model" in it })
        assertTrue(RuleSetValidatorService.problems(noModel.copy(entryNewsGate = EntryNewsGate()), limits).isEmpty(), "off needs no model")
        assertTrue(
            "entryNewsGate.opinionSellMinProbability" in
                assertFailsWith<IllegalArgumentException> { EntryNewsGate(opinionSellMinProbability = bd("1.2")) }.message!!,
        )
        assertFailsWith<IllegalArgumentException> { EntryNewsGate(negativeJudgmentMinProbability = BigDecimal.ZERO) }
        assertFailsWith<IllegalArgumentException> { EntryNewsGate(windowHours = 0) }
    }

    @Test
    fun aSymbolTheGateStoppedOnAnEarlierPathIsTakenForTheLaterPathsAndRecordedOnce() {
        val news = NewsGateInputs(listOf(judgment()), emptyList())
        val r = eval(inputs = RuleInputs(emptyList(), breakouts = listOf(breakout), pullbacks = listOf(pullback), newsGate = news))
        assertTrue(r.intents.isEmpty())
        assertEquals(mapOf("news_negative" to 1), r.breakoutRejections)
        assertEquals(mapOf(Rejection.TAKEN_BY_EARLIER_PATH to 1), r.pullbackRejections, "the later path does not ask the gate again")
        assertEquals(
            "entry.breakout",
            r.newsGateBlocks
                .single()
                .intent.ruleId,
            "one block per candidate symbol, from the first path",
        )

        val unknown = eval(inputs = RuleInputs(emptyList(), breakouts = listOf(breakout), pullbacks = listOf(pullback)))
        assertEquals(mapOf("news_gate_unknown" to 1), unknown.breakoutRejections)
        assertEquals(mapOf(Rejection.TAKEN_BY_EARLIER_PATH to 1), unknown.pullbackRejections)
    }

    @Test
    fun aCandidateBlockedOnItsBarDateStaysBlockedAfterTheNewsLeavesTheWindow() {
        val earlier = NewsGateBlockedCandidate(Market.KR, sym, wed, Rejection.NEWS_NEGATIVE)
        val r =
            eval(
                inputs =
                    RuleInputs(
                        emptyList(),
                        pullbacks = listOf(pullback),
                        newsGate = NewsGateInputs(emptyList(), emptyList(), listOf(earlier)),
                    ),
            )
        assertTrue(r.intents.isEmpty(), "never both blocked and bought for the same signal")
        assertEquals(mapOf("news_negative" to 1), r.pullbackRejections, "the stored reason")
        assertTrue(r.newsGateBlocks.isEmpty(), "the block is already stored")

        val nextDay = pullback.copy(barDate = wed.plusDays(1))
        val fresh =
            eval(
                inputs =
                    RuleInputs(
                        emptyList(),
                        pullbacks = listOf(nextDay),
                        newsGate = NewsGateInputs(emptyList(), emptyList(), listOf(earlier)),
                    ),
            )
        assertEquals(1, fresh.intents.size, "a signal on a later bar date is a new candidate")
        val otherSymbol = earlier.copy(symbol = held)
        assertEquals(
            1,
            eval(
                inputs =
                    RuleInputs(
                        emptyList(),
                        pullbacks = listOf(pullback),
                        newsGate = NewsGateInputs(emptyList(), emptyList(), listOf(otherSymbol)),
                    ),
            ).intents.size,
        )
    }

    @Test
    fun aPathWithoutABarDateUsesTheCompletedBarDateOfItsMarketAndClosesWithoutOne() {
        val judgmentPath =
            gateOn.copy(
                entry = EntryRule(enabled = true, minProbability = bd("0.6")),
                breakout = BreakoutRule(enabled = false),
                pullback = PullbackRule(enabled = false),
            )
        val positive = judgment("j-pos", direction = JudgmentDirection.POSITIVE, p = "0.9", at = now.minusSeconds(60))
        val earlier = NewsGateBlockedCandidate(Market.KR, sym, wed, Rejection.OPINION_SELL)
        val blockedToday = NewsGateInputs(emptyList(), emptyList(), listOf(earlier), mapOf(Market.KR to wed))
        val closes = (1..60).map { DailyClose(wed.minusDays(60L - it), bd((6000 + 10 * it).toString())) }
        val snap = snapshot().let { it.copy(symbols = mapOf(sym to it.symbols.getValue(sym).copy(closes = closes))) }
        val r = eval(judgmentPath, RuleInputs(listOf(positive), newsGate = blockedToday), snap)
        assertEquals(mapOf("opinion_sell" to 1), r.entryRejections)
        val noDate = eval(judgmentPath, RuleInputs(listOf(positive), newsGate = NewsGateInputs(emptyList(), emptyList())), snap)
        assertEquals(mapOf("news_gate_unknown" to 1), noDate.entryRejections, "without a bar date the gate cannot tell; it closes")
        assertEquals(1, noDate.newsGateErrors.size)
        val dated = NewsGateInputs(emptyList(), emptyList(), emptyList(), mapOf(Market.KR to wed))
        assertEquals(1, eval(judgmentPath, RuleInputs(listOf(positive), newsGate = dated), snap).intents.size)
    }

    @Test
    fun aFailureWhileDecidingOneEntryClosesTheGateForThatEntryOnlyAndExitsStillComeOut() {
        val naver = Symbol("035420")
        val second = pullback.copy(symbol = naver, name = "NAVER")
        val failsOnce =
            object : AbstractList<JudgmentInput>() {
                var thrown = false
                override val size: Int
                    get() {
                        if (!thrown) {
                            thrown = true
                            throw IllegalStateException("forced")
                        }
                        return 0
                    }

                override fun get(index: Int): JudgmentInput = throw IndexOutOfBoundsException()
            }
        val position =
            Position(
                PaperBook.RULES,
                symbol = held,
                market = Market.KR,
                quantity = 10,
                avgCost = bd("10000"),
                entryFee = BigDecimal.ZERO,
                openedAt = now.minus(Duration.ofDays(1)),
                entryRuleId = "entry.breakout",
                entryOrderId = OrderId("o-1"),
            )
        val base = snapshot(heldPrice = "9000")
        val snap =
            base.copy(
                symbols = base.symbols + (naver to SymbolSnapshot(naver, Market.KR, bd("7300"), now.minusSeconds(10), emptyList())),
                entryCandidates = base.entryCandidates + naver,
            )
        val r =
            eval(
                gateOn.copy(breakout = BreakoutRule(enabled = false), scope = TradingScope.INDEX_MEMBERS),
                RuleInputs(emptyList(), pullbacks = listOf(pullback, second), newsGate = NewsGateInputs(failsOnce, emptyList())),
                snap,
                Portfolio(PaperBook.RULES, positions = listOf(position)),
            )
        assertEquals(1, r.pullbackRejections["news_gate_unknown"], "${r.pullbackRejections}")
        assertEquals(1, r.intents.count { it.kind == OrderKind.ENTRY }, "the other candidate is decided normally")
        assertEquals(RuleEvaluatorService.STOP_LOSS, r.intents.single { it.kind == OrderKind.EXIT }.ruleId)
        assertTrue(r.newsGateErrors.single().contains("IllegalStateException"), "${r.newsGateErrors}")
        assertTrue(r.newsGateBlocks.isEmpty())
    }

    @Test
    fun priceOnlyRulesCannotTurnTheNewsGateOn() {
        val priceOnly = gateOn.copy(priceOnly = true)
        assertTrue(
            RuleSetValidatorService.problems(priceOnly, limits).any { "entryNewsGate.enabled" in it && "priceOnly" in it },
            "${RuleSetValidatorService.problems(priceOnly, limits)}",
        )
        assertTrue(RuleSetValidatorService.problems(priceOnly.copy(entryNewsGate = EntryNewsGate()), limits).none { "entryNewsGate" in it })
    }
}
