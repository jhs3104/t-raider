package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.ExitRules
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.MarketSnapshot
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OpinionInput
import com.traid.trading.command.domain.vo.OpinionRule
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.SymbolSnapshot
import com.traid.trading.command.domain.vo.TradingLimits
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-0032: exit.opinion_sell. */
class RuleEvaluatorOpinionSellTest {
    private val now = Instant.parse("2026-12-01T01:00:00Z")
    private val sym = Symbol("005930")
    private val model = "ollama:qwen3:30b"
    private val openedAt = Instant.parse("2026-11-30T01:00:00Z")
    private val rules =
        RuleSet(
            version = "v32",
            primaryModel = "jev",
            opinion = OpinionRule(enabled = false, model = model, promptVersion = "opinion-v2"),
            exit = ExitRules(opinionSellMinProbability = BigDecimal("0.8")),
        )

    private fun bd(s: String) = BigDecimal(s)

    private fun closes(): List<DailyClose> {
        val days = generateSequence(LocalDate.of(2026, 11, 30)) { it.minusDays(1) }.take(20).toList().reversed()
        return days.map { DailyClose(it, bd("100")) }
    }

    private fun snapshot(last: String = "100") =
        MarketSnapshot(
            now,
            mapOf(sym to SymbolSnapshot(sym, Market.KR, bd(last), now.minusSeconds(10), closes())),
            emptySet(),
            bd("1400"),
        )

    private fun position() =
        Position(PaperBook.RULES, sym, Market.KR, 3, bd("100"), BigDecimal.ZERO, openedAt, "entry.judgment_sma", OrderId("e1"))

    private fun sell(
        id: String = "op-s1",
        action: OpinionAction = OpinionAction.SELL,
        p: String = "0.85",
        at: Instant = now.minus(Duration.ofMinutes(5)),
        threshold: String = "0.6",
        modelId: String = model,
        promptVersion: String = "opinion-v2",
        withheld: Boolean = false,
        late: Boolean = false,
    ) = OpinionInput(id, sym, Market.KR, modelId, promptVersion, action, bd(p), bd(threshold), withheld, late, at, "cluster-1")

    private fun exits(
        opinions: List<OpinionInput>,
        last: String = "100",
        r: RuleSet = rules,
        judgments: List<JudgmentInput> = emptyList(),
    ): List<OrderIntent> =
        RuleEvaluatorService
            .evaluate(
                r,
                snapshot(last),
                RuleInputs(judgments, exitOpinions = opinions),
                Portfolio(PaperBook.RULES, positions = listOf(position())),
                now,
            ).filter { it.kind == OrderKind.EXIT }

    @Test
    fun aConfidentSellOpinionOnAHeldSymbolExitsWithTheOpinionInTheSnapshot() {
        val i = exits(listOf(sell())).single()
        assertEquals(RuleEvaluatorService.OPINION_SELL, i.ruleId)
        assertEquals(Side.SELL, i.side)
        assertEquals(3, i.quantity)
        assertEquals(listOf("op-s1"), i.snapshot.agentMessageIds)
        val v = i.snapshot.values
        assertEquals("0.85", v["opinionSellProbability"])
        assertEquals(model, v["opinionSellModelId"])
        assertEquals("opinion-v2", v["opinionSellPromptVersion"])
        assertEquals("0.8", v["opinionSellMinProbability"])
        assertEquals("", v["alsoTriggered"])
        assertNull(v["opinionMessageId"])
    }

    @Test
    fun eachUnmetConditionKeepsTheRuleFromFiring() {
        val misses =
            mapOf(
                "buy" to sell(action = OpinionAction.BUY),
                "hold" to sell(action = OpinionAction.HOLD),
                "other model" to sell(modelId = "jev"),
                "other prompt version" to sell(promptVersion = "opinion-v1"),
                "withheld" to sell(withheld = true),
                "late" to sell(late = true),
                "below probability" to sell(p = "0.79"),
                "threshold above the rule" to sell(threshold = "0.85"),
                "before openedAt" to sell(at = openedAt.minusSeconds(1)),
                "stale" to sell(at = now.minus(Duration.ofMinutes(31))),
                "from the future" to sell(at = now.plusSeconds(1)),
            )
        for ((name, op) in misses) assertTrue(exits(listOf(op)).isEmpty(), name)
        assertEquals(1, exits(listOf(sell(p = "0.8", threshold = "0.8"))).size)
    }

    @Test
    fun anOpinionForAnotherSymbolDoesNotExit() {
        val other = sell().copy(symbol = Symbol("000660"))
        assertTrue(exits(listOf(other)).isEmpty())
    }

    @Test
    fun anOpinionFromAnotherMarketDoesNotExit() {
        assertTrue(exits(listOf(sell().copy(market = Market.US))).isEmpty())
    }

    @Test
    fun nullTurnsTheRuleOff() {
        val off = rules.copy(exit = ExitRules(opinionSellMinProbability = null))
        assertTrue(exits(listOf(sell(p = "0.99")), r = off).isEmpty())
        assertNull(ExitRules().opinionSellMinProbability)
    }

    @Test
    fun stopLossKeepsTheRuleIdAndTheOpinionIsAlsoTriggered() {
        val i = exits(listOf(sell()), last = "94").single()
        assertEquals(RuleEvaluatorService.STOP_LOSS, i.ruleId)
        assertEquals(RuleEvaluatorService.OPINION_SELL, i.snapshot.values["alsoTriggered"])
        assertEquals(listOf("op-s1"), i.snapshot.agentMessageIds)
    }

    @Test
    fun negativeJudgmentComesFirstAndTakeProfitAfter() {
        val neg =
            JudgmentInput(
                "n1",
                sym,
                Market.KR,
                JudgmentDirection.NEGATIVE,
                bd("0.9"),
                "jev",
                now.minusSeconds(60),
                false,
                false,
                false,
                true,
            )
        val withNeg = exits(listOf(sell()), judgments = listOf(neg)).single()
        assertEquals(RuleEvaluatorService.NEGATIVE_JUDGMENT, withNeg.ruleId)
        assertEquals(RuleEvaluatorService.OPINION_SELL, withNeg.snapshot.values["alsoTriggered"])
        val profit = exits(listOf(sell()), last = "111").single()
        assertEquals(RuleEvaluatorService.OPINION_SELL, profit.ruleId)
        assertEquals(RuleEvaluatorService.TAKE_PROFIT, profit.snapshot.values["alsoTriggered"])
    }

    @Test
    fun theMostConfidentSellOpinionIsRecorded() {
        val i = exits(listOf(sell("op-a", p = "0.82"), sell("op-b", p = "0.9"))).single()
        assertEquals(listOf("op-b"), i.snapshot.agentMessageIds)
        assertEquals("0.9", i.snapshot.values["opinionSellProbability"])
    }

    @Test
    fun exitOpinionsNeverEnterEvenWhenTheOpinionPathIsOn() {
        val on = rules.copy(opinion = rules.opinion.copy(enabled = true))
        val buy = sell(id = "op-b1", action = OpinionAction.BUY, p = "0.95")
        val out =
            RuleEvaluatorService.evaluate(
                on,
                snapshot(),
                RuleInputs(emptyList(), exitOpinions = listOf(buy)),
                Portfolio(PaperBook.RULES),
                now,
            )
        assertTrue(out.isEmpty())
    }

    @Test
    fun validationFailsClosed() {
        val limits = TradingLimits()
        assertTrue(RuleSetValidatorService.problems(rules, limits).isEmpty())
        for (bad in listOf("0", "-0.1", "1.01")) {
            val r = rules.copy(exit = ExitRules(opinionSellMinProbability = bd(bad)))
            assertTrue(RuleSetValidatorService.problems(r, limits).any { "exit.opinionSellMinProbability must be in (0, 1]" in it }, bad)
        }
        val noModel = rules.copy(opinion = rules.opinion.copy(model = ""))
        assertTrue(RuleSetValidatorService.problems(noModel, limits).any { "exit.opinionSellMinProbability requires opinion.model" in it })
        val noPrompt = rules.copy(opinion = rules.opinion.copy(promptVersion = ""))
        assertTrue(
            RuleSetValidatorService
                .problems(
                    noPrompt,
                    limits,
                ).any { "exit.opinionSellMinProbability requires opinion.promptVersion" in it },
        )
        val off = noModel.copy(exit = ExitRules(opinionSellMinProbability = null))
        assertTrue(RuleSetValidatorService.problems(off, limits).isEmpty())
        val clash = rules.copy(opinion = rules.opinion.copy(id = RuleEvaluatorService.OPINION_SELL))
        assertTrue(RuleSetValidatorService.problems(clash, limits).any { "exit.opinion_sell" in it && "more than once" in it })
    }
}
