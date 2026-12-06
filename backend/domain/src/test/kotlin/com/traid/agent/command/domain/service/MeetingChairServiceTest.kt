package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingEndReason
import com.traid.agent.command.domain.vo.PostCheckFailure
import com.traid.agent.command.domain.vo.PostFields
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.Stance
import com.traid.agent.command.domain.vo.SymbolStance
import com.traid.agent.command.domain.vo.TeamAction
import com.traid.agent.command.domain.vo.TeamPrompts
import com.traid.agent.command.domain.vo.TeamRole
import com.traid.agent.command.domain.vo.Validation
import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeetingChairServiceTest {
    private val budget = MeetingBudget()
    private val early = Duration.ofMinutes(5)
    private val late = Duration.ofMinutes(20)

    @Test
    fun aRoundEndsTheMeetingOnTimeReadinessQuietOrTheLastRound() {
        assertNull(MeetingChairService.afterRound(budget, 1, traderReady = false, newPosts = 3, elapsed = early))
        assertEquals(MeetingEndReason.TRADER_READY, MeetingChairService.afterRound(budget, 1, true, 3, early))
        assertEquals(MeetingEndReason.QUIET_ROUND, MeetingChairService.afterRound(budget, 2, false, 0, early))
        assertEquals(MeetingEndReason.BUDGET_ROUNDS, MeetingChairService.afterRound(budget, 6, false, 2, early))
        assertNull(MeetingChairService.afterRound(budget, 5, false, 2, early))
        // 시간이 다했으면 매매가 준비됐어도 예산 초과다.
        assertEquals(MeetingEndReason.BUDGET_TIME, MeetingChairService.afterRound(budget, 1, true, 3, late))
        assertTrue(MeetingEndReason.BUDGET_TIME.budgetExceeded)
        assertTrue(MeetingEndReason.BUDGET_ROUNDS.budgetExceeded)
        assertFalse(MeetingEndReason.TRADER_READY.budgetExceeded)
        assertFalse(MeetingEndReason.QUIET_ROUND.budgetExceeded)
    }

    @Test
    fun theChairKeepsCallsForTheRiskReviewAndTheDecision() {
        assertNull(MeetingChairService.beforeCall(budget, 37, early))
        assertEquals(MeetingEndReason.BUDGET_CALLS, MeetingChairService.beforeCall(budget, 38, early))
        assertEquals(MeetingEndReason.BUDGET_TIME, MeetingChairService.beforeCall(budget, 0, late))
        assertTrue(MeetingChairService.closingCallAllowed(budget, 39, early))
        assertFalse(MeetingChairService.closingCallAllowed(budget, 40, early))
        assertFalse(MeetingChairService.closingCallAllowed(budget, 0, late))
    }

    @Test
    fun aLateDecisionTurnsTheMeetingEndIntoBudgetTime() {
        assertEquals(MeetingEndReason.BUDGET_TIME, MeetingChairService.closingEnd(MeetingEndReason.TRADER_READY, true))
        assertEquals(MeetingEndReason.BUDGET_TIME, MeetingChairService.closingEnd(MeetingEndReason.QUIET_ROUND, true))
        assertEquals(MeetingEndReason.BUDGET_ROUNDS, MeetingChairService.closingEnd(MeetingEndReason.BUDGET_ROUNDS, true))
        assertEquals(MeetingEndReason.TRADER_READY, MeetingChairService.closingEnd(MeetingEndReason.TRADER_READY, false))
        for (r in MeetingEndReason.entries) {
            for (late in listOf(true, false)) {
                val end = MeetingChairService.closingEnd(r, late)
                assertTrue(!late || end.budgetExceeded, "$r $late")
            }
        }
    }

    @Test
    fun theAgendaIsEveryHoldingAndAtMostFiveCandidates() {
        val holdings = listOf(Symbol("000660"), Symbol("005380"))
        val pool = (1..9).map { Symbol("00000$it") } + holdings
        val stances =
            listOf(
                SymbolStance(Symbol("000001"), Stance.NEGATIVE, BigDecimal("0.9")),
                SymbolStance(Symbol("000002"), Stance.POSITIVE, BigDecimal("0.5")),
                SymbolStance(Symbol("000003"), Stance.POSITIVE, BigDecimal("0.8")),
                SymbolStance(Symbol("000004"), Stance.NEUTRAL, BigDecimal("0.9")),
                SymbolStance(Symbol("000005"), Stance.POSITIVE, BigDecimal("0.7")),
                SymbolStance(Symbol("000006"), Stance.NEUTRAL, BigDecimal("0.2")),
                SymbolStance(Symbol("000007"), Stance.POSITIVE, BigDecimal("0.6")),
                SymbolStance(Symbol("000660"), Stance.POSITIVE, BigDecimal("1")),
                SymbolStance(Symbol("999999"), Stance.POSITIVE, BigDecimal("1")),
            )
        val briefing = PostFields("후보를 골랐다", stances, emptyList(), emptyList(), false)
        val agenda = MeetingChairService.agenda(holdings, pool, briefing)
        assertEquals(
            listOf("000660", "005380", "000003", "000005", "000007", "000002", "000004"),
            agenda.map { it.value },
        )
        assertEquals(holdings, MeetingChairService.agenda(holdings, pool, null))
        assertEquals(emptyList(), MeetingChairService.agenda(emptyList(), pool, null))
    }

    @Test
    fun postsAboutSymbolsOffTheAgendaOrFailingTheCheckAreDiscarded() {
        val known = listOf(Symbol("005930"))

        fun post(
            text: String,
            symbol: String = "005930",
            to: List<String> = listOf("ALL"),
        ) = postValues(text, listOf(stance(symbol)), to)

        assertIs<MeetingChairService.PostParse.Ok>(MeetingChairService.parsePost(post("수급이 좋다"), known))
        assertEquals(
            MeetingChairService.PostParse.Discard(PostCheckFailure.UNKNOWN_SYMBOL.wire),
            MeetingChairService.parsePost(post("수급이 좋다", "000660"), known),
        )
        assertEquals(
            MeetingChairService.PostParse.Discard(PostCheckFailure.INSTRUCTION_LIKE.wire),
            MeetingChairService.parsePost(post("지금 사라"), known),
        )
        assertEquals(
            MeetingChairService.PostParse.Discard(RejectionReason.SCHEMA_INVALID.wire),
            MeetingChairService.parsePost(post("수급이 좋다", to = listOf("ALL", "RISK")), known),
        )
        assertEquals(
            MeetingChairService.PostParse.Discard(RejectionReason.SCHEMA_INVALID.wire),
            MeetingChairService.parsePost(postValues("둘", listOf(stance("005930"), stance("005930")), listOf("ALL")), known),
        )
        val ok = MeetingChairService.parsePost(post("리스크에게 묻는다", to = listOf("RISK")), known) as MeetingChairService.PostParse.Ok
        assertEquals(listOf(TeamRole.RISK), ok.fields.to)
    }

    @Test
    fun anyBadRowDiscardsTheWholeDecision() {
        val agenda = listOf(Symbol("005930"), Symbol("000660"))

        fun parse(vararg rows: Map<String, Any?>) = MeetingChairService.parseDecision(decisionValues(*rows), Market.KR, agenda, false)

        assertEquals(
            MeetingChairService.DecisionParse.Discard(RejectionReason.ENUM_UNKNOWN.wire),
            parse(row("005930", "hold"), row("035420", "buy")),
        )
        assertEquals(
            MeetingChairService.DecisionParse.Discard(RejectionReason.SCHEMA_INVALID.wire),
            parse(row("005930", "buy"), row("005930", "hold")),
        )
        assertEquals(
            MeetingChairService.DecisionParse.Discard(RejectionReason.SCHEMA_INVALID.wire),
            parse(row("005930", "hold"), row("000660", "buy", supporters = listOf("RISK"), opposers = listOf("RISK"))),
        )
        assertEquals(
            MeetingChairService.DecisionParse.Discard(RejectionReason.OUT_OF_RANGE.wire),
            parse(row("005930", "buy", stop = 0)),
        )
        val ok = parse(row("005930", "buy"), row("000660", "sell"))
        assertIs<MeetingChairService.DecisionParse.Ok>(ok)
        assertEquals(listOf(TeamAction.BUY, TeamAction.SELL), ok.items.map { it.action })
        assertEquals(0, ok.droppedBuys)
    }

    @Test
    fun aBudgetExceededDecisionKeepsSellsAndHoldsButNoBuys() {
        val agenda = listOf(Symbol("005930"), Symbol("000660"), Symbol("005380"))
        val d =
            MeetingChairService.parseDecision(
                decisionValues(row("005930", "buy"), row("000660", "sell"), row("005380", "hold")),
                Market.KR,
                agenda,
                budgetExceeded = true,
            ) as MeetingChairService.DecisionParse.Ok
        assertEquals(listOf(TeamAction.SELL, TeamAction.HOLD), d.items.map { it.action })
        assertEquals(1, d.droppedBuys)
    }

    @Test
    fun targetWeightIsRoundedToFourPlacesAndABuyRoundedToZeroIsDropped() {
        val agenda = listOf(Symbol("005930"), Symbol("000660"), Symbol("005380"))
        val d =
            MeetingChairService.parseDecision(
                decisionValues(
                    row("005930", "buy", weight = 0.00004),
                    row("000660", "buy", weight = 0.12345),
                    row("005380", "hold", weight = 0.00004),
                ),
                Market.KR,
                agenda,
                false,
            ) as MeetingChairService.DecisionParse.Ok
        assertEquals(listOf("000660", "005380"), d.items.map { it.symbol.value })
        assertEquals(BigDecimal("0.1235"), d.items[0].targetWeight)
        assertEquals(BigDecimal("0.0000"), d.items[1].targetWeight)
        assertEquals(1, d.droppedBuys)
    }

    private fun stance(symbol: String) = mapOf("symbol" to symbol, "stance" to "POSITIVE", "confidence" to 0.7)

    private fun postValues(
        text: String,
        stances: List<Map<String, Any?>>,
        to: List<String>,
    ): Map<String, Any?> =
        valid(TeamPrompts.POST.validate(mapOf("text" to text, "stances" to stances, "reasonCodes" to listOf("OTHER"), "to" to to)))

    private fun row(
        symbol: String,
        action: String,
        weight: Double = 0.5,
        stop: Number? = null,
        supporters: List<String> = listOf("STOCK_ANALYST"),
        opposers: List<String> = emptyList(),
    ): Map<String, Any?> =
        mapOf(
            "symbol" to symbol,
            "action" to action,
            "targetWeight" to weight,
            "stopPrice" to stop,
            "targetPrice" to null,
            "holdingDays" to 5,
            "reasonCodes" to listOf("CHART_BREAKOUT"),
            "supporters" to supporters,
            "opposers" to opposers,
        )

    private fun decisionValues(vararg rows: Map<String, Any?>): Map<String, Any?> =
        valid(TeamPrompts.DECISION.validate(mapOf("decisions" to rows.toList())))

    private fun valid(v: Validation): Map<String, Any?> = (v as Validation.Valid).values
}
