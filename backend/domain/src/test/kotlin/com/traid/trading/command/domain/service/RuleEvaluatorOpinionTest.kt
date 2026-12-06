package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.MarketSnapshot
import com.traid.trading.command.domain.vo.MoodGate
import com.traid.trading.command.domain.vo.MoodInput
import com.traid.trading.command.domain.vo.MoodState
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OpinionInput
import com.traid.trading.command.domain.vo.OpinionRule
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.SymbolSnapshot
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuleEvaluatorOpinionTest {
    private val now = Instant.parse("2026-11-25T01:00:00Z")
    private val today = LocalDate.parse("2026-11-25")
    private val sym = Symbol("005930")
    private val model = "ollama:qwen3:30b"
    private val opinionOn = OpinionRule(enabled = true, model = model)
    private val gateOn = MoodGate(enabled = true)
    private val rules = RuleSet(version = "v3", primaryModel = "jev", opinion = opinionOn, moodGate = gateOn)

    private fun bd(s: String) = BigDecimal(s)

    private fun closes(lastClose: String = "105"): List<DailyClose> {
        val days = generateSequence(LocalDate.of(2026, 11, 24)) { it.minusDays(1) }.take(20).toList().reversed()
        return days.mapIndexed { i, d -> DailyClose(d, if (i == 19) bd(lastClose) else bd("100")) }
    }

    private fun snapshot(
        closes: List<DailyClose> = closes(),
        candidates: Set<Symbol> = setOf(sym),
        opinionSymbols: Set<Symbol> = setOf(sym),
    ) = MarketSnapshot(
        now,
        mapOf(sym to SymbolSnapshot(sym, Market.KR, bd("106"), now.minusSeconds(10), closes)),
        candidates,
        bd("1400"),
        opinionSymbols = opinionSymbols,
    )

    private fun opinion(
        id: String = "op-1",
        action: OpinionAction = OpinionAction.BUY,
        p: String = "0.85",
        at: Instant = now.minus(Duration.ofMinutes(5)),
        threshold: String = "0.6",
        modelId: String = model,
        promptVersion: String = "opinion-v2",
        withheld: Boolean = false,
        late: Boolean = false,
    ) = OpinionInput(id, sym, Market.KR, modelId, promptVersion, action, bd(p), bd(threshold), withheld, late, at, "cluster-1")

    private fun mood(
        state: MoodState = MoodState.RISK_ON,
        date: LocalDate = today,
        promptVersion: String = "mood-v1",
        at: Instant = now.minus(Duration.ofHours(1)),
        id: String = "mood-kr",
    ) = MoodInput(id, Market.KR, date, promptVersion, state, false, at)

    private fun eval(
        opinions: List<OpinionInput> = listOf(opinion()),
        moods: List<MoodInput> = listOf(mood()),
        r: RuleSet = rules,
        portfolio: Portfolio = Portfolio(PaperBook.RULES),
        snap: MarketSnapshot = snapshot(),
        judgments: List<JudgmentInput> = emptyList(),
    ): RuleEvaluatorService.Evaluation {
        val usable = CandidateSelectorService.usableOpinions(r, opinions, now)
        return RuleEvaluatorService.evaluateDetailed(r, snap, RuleInputs(judgments, opinions = usable, moods = moods), portfolio, now)
    }

    @Test
    fun aBuyOpinionAboveTheSmaEntersWithItsIdsInTheSnapshot() {
        val e = eval()
        val i = e.intents.single()
        assertEquals("entry.opinion", i.ruleId)
        assertEquals(Side.BUY, i.side)
        assertEquals(2830, i.quantity)
        assertEquals(listOf("op-1", "mood-kr"), i.snapshot.agentMessageIds)
        assertTrue(i.snapshot.judgmentIds.isEmpty())
        val v = i.snapshot.values
        assertEquals("op-1", v["opinionMessageId"])
        assertEquals("0.85", v["opinionProbability"])
        assertEquals("opinion-v2", v["opinionPromptVersion"])
        assertEquals("cluster-1", v["opinionTriggerClusterId"])
        assertEquals("mood-kr", v["moodMessageId"])
        assertEquals("RISK_ON", v["moodState"])
        assertEquals("2026-11-25", v["moodSessionDate"])
        assertEquals("1", v["moodFactor"])
        assertEquals("v3", v["ruleSetVersion"])
    }

    @Test
    fun aNeutralMoodHalvesTheSize() {
        val i = eval(moods = listOf(mood(MoodState.NEUTRAL))).intents.single()
        assertEquals(1415, i.quantity)
        assertEquals("NEUTRAL", i.snapshot.values["moodState"])
        assertEquals("0.5", i.snapshot.values["moodFactor"])
    }

    @Test
    fun riskOffBlocksNewBuysOnTheOpinionPath() {
        val e = eval(moods = listOf(mood(MoodState.RISK_OFF)))
        assertTrue(e.intents.isEmpty())
        assertEquals(mapOf(Rejection.MOOD_RISK_OFF to 1), e.opinionRejections)
    }

    @Test
    fun unknownMissingStaleOrOtherVersionMoodsAreUnavailable() {
        for (moods in listOf(
            listOf(mood(MoodState.UNKNOWN)),
            emptyList(),
            listOf(mood(date = today.minusDays(1))),
            listOf(mood(promptVersion = "mood-v2")),
            listOf(mood(at = now.plusSeconds(60))),
        )) {
            val e = eval(moods = moods)
            assertTrue(e.intents.isEmpty(), "no entry for $moods")
            assertEquals(mapOf(Rejection.MOOD_UNAVAILABLE to 1), e.opinionRejections)
        }
    }

    @Test
    fun theGateAppliesOnlyToTheChosenPathsAndNeverToTheJudgmentPath() {
        val judgment =
            JudgmentInput(
                "j1",
                sym,
                Market.KR,
                JudgmentDirection.POSITIVE,
                bd("0.9"),
                "jev",
                now.minusSeconds(60),
                false,
                false,
                false,
                true,
            )
        val withJudgment =
            eval(
                opinions = emptyList(),
                moods = listOf(mood(MoodState.RISK_OFF)),
                snap = snapshot(opinionSymbols = emptySet()),
                judgments = listOf(judgment),
            )
        assertEquals(listOf("entry.judgment_sma"), withJudgment.intents.map { it.ruleId })
        val off = eval(moods = emptyList(), r = rules.copy(moodGate = MoodGate(enabled = false)))
        val i = off.intents.single()
        assertEquals("NOT_GATED", i.snapshot.values["moodState"])
        assertEquals(listOf("op-1"), i.snapshot.agentMessageIds)
    }

    @Test
    fun theSameOpinionIdNeverBuysTwice() {
        val used = Portfolio(PaperBook.RULES, usedOpinionIds = setOf("op-1"))
        val e = eval(portfolio = used)
        assertTrue(e.intents.isEmpty())
        assertEquals(mapOf(Rejection.OPINION_USED to 1), e.opinionRejections)
        assertEquals(1, eval(portfolio = Portfolio(PaperBook.RULES, usedJudgmentIds = setOf("op-1"))).intents.size)
    }

    @Test
    fun sellHoldWithheldLateStaleWrongModelOrLowProbabilityOpinionsAreNotUsed() {
        for (op in listOf(
            opinion(action = OpinionAction.SELL),
            opinion(action = OpinionAction.HOLD),
            opinion(withheld = true),
            opinion(late = true),
            opinion(p = "0.79"),
            opinion(at = now.minus(Duration.ofMinutes(31))),
            opinion(at = now.plusSeconds(1)),
            opinion(modelId = "ollama:other"),
            opinion(promptVersion = "opinion-v1"),
        )) {
            assertTrue(eval(opinions = listOf(op)).intents.isEmpty(), "must not buy on $op")
        }
    }

    @Test
    fun theOpinionStillPassesTheTechnicalFilterAndHoldings() {
        val below = eval(snap = snapshot(closes = closes("99")))
        assertEquals(mapOf(Rejection.NOT_ABOVE_SMA to 1), below.opinionRejections)
        val held =
            eval(
                portfolio =
                    Portfolio(
                        PaperBook.RULES,
                        positions =
                            listOf(
                                Position(
                                    PaperBook.RULES,
                                    sym,
                                    Market.KR,
                                    1,
                                    bd("100"),
                                    BigDecimal.ZERO,
                                    now,
                                    "entry.opinion",
                                    OrderId("e1"),
                                ),
                            ),
                    ),
            )
        assertEquals(mapOf(Rejection.ALREADY_HELD_OR_OPEN to 1), held.opinionRejections)
        val notCandidate = eval(snap = snapshot(candidates = emptySet(), opinionSymbols = emptySet()))
        assertEquals(mapOf(Rejection.NOT_CANDIDATE to 1), notCandidate.opinionRejections)
    }

    @Test
    fun aSymbolTakenByAnEarlierPathIsNotBoughtAgain() {
        val judgment =
            JudgmentInput(
                "j1",
                sym,
                Market.KR,
                JudgmentDirection.POSITIVE,
                bd("0.9"),
                "jev",
                now.minusSeconds(60),
                false,
                false,
                false,
                true,
            )
        val e = eval(snap = snapshot(opinionSymbols = emptySet()), judgments = listOf(judgment))
        assertEquals(listOf("entry.judgment_sma"), e.intents.map { it.ruleId })
        assertEquals(mapOf(Rejection.TAKEN_BY_EARLIER_PATH to 1), e.opinionRejections)
    }

    @Test
    fun aSymbolOnlyTheOpinionPathRaisedIsNotAJudgmentPathCandidate() {
        val judgment =
            JudgmentInput(
                "j1",
                sym,
                Market.KR,
                JudgmentDirection.POSITIVE,
                bd("0.9"),
                "jev",
                now.minusSeconds(60),
                false,
                false,
                false,
                true,
            )
        val e = eval(opinions = emptyList(), judgments = listOf(judgment))
        assertTrue(e.intents.isEmpty())
        assertEquals(mapOf(Rejection.NOT_CANDIDATE to 1), e.entryRejections)
    }

    @Test
    fun anOpinionStoredWithAHigherWithholdThresholdTurnsOffOnlyThatPath() {
        val e = eval(opinions = listOf(opinion(threshold = "0.9", p = "0.85")))
        assertTrue(e.intents.isEmpty())
        assertEquals(mapOf(Rejection.OPINION_THRESHOLD to 1), e.opinionRejections)
    }

    @Test
    fun theOpinionPathIsOffByDefaultAndInThePriceOnlyVariant() {
        val defaults = RuleSet(version = "v", primaryModel = "jev")
        assertEquals(false, defaults.opinion.enabled)
        assertEquals(false, defaults.moodGate.enabled)
        assertTrue(eval(r = defaults).intents.isEmpty())
        assertTrue(eval(r = rules.copy(priceOnly = true)).intents.none { it.ruleId == "entry.opinion" })
    }

    @Test
    fun exitsAndProtectiveOrdersIgnoreTheMood() {
        val pos =
            Position(
                PaperBook.RULES,
                sym,
                Market.KR,
                10,
                bd("120"),
                BigDecimal.ZERO,
                now.minus(Duration.ofDays(1)),
                "entry.opinion",
                OrderId("e1"),
            )
        val e = eval(opinions = emptyList(), moods = emptyList(), portfolio = Portfolio(PaperBook.RULES, positions = listOf(pos)))
        assertEquals(listOf(RuleEvaluatorService.STOP_LOSS), e.intents.map { it.ruleId })
        assertNull(
            e.intents
                .single()
                .snapshot.values["moodState"],
        )
    }

    @Test
    fun theGateDecisionIsAPureFunctionOfStateAndDate() {
        assertEquals(BigDecimal.ONE, MoodGatePolicyService.decide(gateOn, "entry.opinion", Market.KR, listOf(mood()), now).factor)
        assertEquals(
            bd("0.5"),
            MoodGatePolicyService.decide(gateOn, "entry.opinion", Market.KR, listOf(mood(MoodState.NEUTRAL)), now).factor,
        )
        val other = MoodGatePolicyService.decide(gateOn, "entry.breakout", Market.KR, emptyList(), now)
        assertEquals(false, other.applied)
        assertEquals(BigDecimal.ONE, other.factor)
        val us =
            MoodInput("m-us", Market.US, LocalDate.parse("2026-11-24"), "mood-v1", MoodState.RISK_ON, false, now.minus(Duration.ofHours(2)))
        assertEquals(Rejection.MOOD_UNAVAILABLE, MoodGatePolicyService.decide(gateOn, "entry.opinion", Market.KR, listOf(us), now).reason)
    }

    @Test
    fun unfilteredOpinionsThatReachTheEvaluatorAreStillNotBought() {
        val bad =
            listOf(
                opinion(action = OpinionAction.SELL),
                opinion(action = OpinionAction.HOLD),
                opinion(withheld = true),
                opinion(late = true),
                opinion(p = "0.7"),
                opinion(promptVersion = "opinion-v0"),
                opinion(modelId = "other"),
            )
        for (op in bad) {
            val e =
                RuleEvaluatorService.evaluateDetailed(
                    rules,
                    snapshot(),
                    RuleInputs(emptyList(), opinions = listOf(op), moods = listOf(mood())),
                    Portfolio(PaperBook.RULES),
                    now,
                )
            assertTrue(e.intents.isEmpty(), "bought $op")
        }
    }
}
