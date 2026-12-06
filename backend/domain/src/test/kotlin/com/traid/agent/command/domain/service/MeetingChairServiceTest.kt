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
import com.traid.agent.command.domain.vo.TeamTool
import com.traid.agent.command.domain.vo.ToolCallKey
import com.traid.agent.command.domain.vo.ToolRequest
import com.traid.agent.command.domain.vo.ToolRequestRejection
import com.traid.agent.command.domain.vo.Validation
import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        assertFalse(MeetingEndReason.TIME_RESERVE.budgetExceeded)
    }

    @Test
    fun theChairKeepsTwoMinutesForTheRiskReviewAndTheDecisionAndDoesNotCountCalls() {
        // 호출 수는 인자에도 없다(ADR-0040). 시간만 본다.
        assertNull(MeetingChairService.beforeCall(budget, early))
        assertNull(MeetingChairService.beforeCall(budget, Duration.ofMinutes(18)))
        assertEquals(MeetingEndReason.TIME_RESERVE, MeetingChairService.beforeCall(budget, Duration.ofMinutes(18).plusSeconds(1)))
        assertEquals(MeetingEndReason.BUDGET_TIME, MeetingChairService.beforeCall(budget, late))
        assertTrue(MeetingChairService.closingCallAllowed(budget, Duration.ofMinutes(19)))
        assertFalse(MeetingChairService.closingCallAllowed(budget, late))
        assertTrue(MeetingChairService.discussionTimeLeft(MeetingBudget.EVENT, Duration.ofMinutes(10)))
        assertFalse(MeetingChairService.discussionTimeLeft(MeetingBudget.EVENT, Duration.ofMinutes(11)))
    }

    @Test
    fun aRoundIsNotOpenedWithLessThanTwoMinutesLeft() {
        val tight = Duration.ofSeconds(18 * 60 + 1)
        assertNull(MeetingChairService.afterRound(budget, 2, false, 3, Duration.ofMinutes(18)))
        assertEquals(MeetingEndReason.TIME_RESERVE, MeetingChairService.afterRound(budget, 2, false, 3, tight))
        // 마지막 라운드와 매매 준비가 먼저다.
        assertEquals(MeetingEndReason.BUDGET_ROUNDS, MeetingChairService.afterRound(budget, 6, false, 3, tight))
        assertEquals(MeetingEndReason.TRADER_READY, MeetingChairService.afterRound(budget, 2, true, 3, tight))
    }

    @Test
    fun aBudgetLooserThanTheAdrIsRefused() {
        assertEquals(MeetingBudget(6, Duration.ofMinutes(20), 30), budget)
        assertEquals(MeetingBudget(4, Duration.ofMinutes(12), 15), MeetingBudget.EVENT)
        assertFailsWith<IllegalArgumentException> { MeetingBudget(maxRounds = 7) }
        assertFailsWith<IllegalArgumentException> { MeetingBudget(maxRounds = 0) }
        assertFailsWith<IllegalArgumentException> { MeetingBudget(maxDuration = Duration.ofMinutes(21)) }
        assertFailsWith<IllegalArgumentException> { MeetingBudget(maxDuration = Duration.ofMinutes(2)) }
        assertFailsWith<IllegalArgumentException> { MeetingBudget(maxToolRequests = 31) }
        assertTrue(MeetingBudget.EVENT.within(budget))
        assertFalse(MeetingBudget(5, Duration.ofMinutes(12), 15).within(MeetingBudget.EVENT))
        assertFalse(MeetingBudget(4, Duration.ofMinutes(13), 15).within(MeetingBudget.EVENT))
        assertFalse(MeetingBudget(4, Duration.ofMinutes(12), 16).within(MeetingBudget.EVENT))
    }

    private val kr = Market.KR
    private val samsung = Symbol("005930")
    private val hynix = Symbol("000660")
    private val onAgenda = listOf(samsung, hynix)

    private fun check(
        role: TeamRole,
        vararg requests: ToolRequest,
        seen: Set<ToolCallKey> = emptySet(),
        runSoFar: Int = 0,
        meetingBudget: MeetingBudget = budget,
        postDiscarded: Boolean = false,
        followUpTime: Boolean = true,
    ) = MeetingChairService.checkToolRequests(
        role,
        requests.toList(),
        kr,
        onAgenda,
        seen,
        runSoFar,
        meetingBudget,
        postDiscarded,
        followUpTime,
    )

    @Test
    fun toolRequestsOutsideTheChairsRulesAreRejectedWithAReason() {
        fun rejection(
            role: TeamRole,
            r: ToolRequest,
        ) = check(role, r).single().rejection

        assertNull(rejection(TeamRole.STOCK_ANALYST, ToolRequest(TeamTool.CHART_LEVELS, kr, listOf(samsung))))
        assertEquals(
            ToolRequestRejection.NOT_ALLOWED,
            rejection(TeamRole.STOCK_ANALYST, ToolRequest(TeamTool.MARKET_MOOD, kr, emptyList())),
        )
        assertEquals(ToolRequestRejection.NOT_ALLOWED, rejection(TeamRole.MARKET_ANALYST, ToolRequest(TeamTool.TEAM_BOOK, kr, emptyList())))
        for (role in TeamRole.entries - TeamRole.NEWS_ANALYST) {
            assertEquals(
                ToolRequestRejection.HEADLINES_NEWS_ONLY,
                rejection(role, ToolRequest(TeamTool.HEADLINES, kr, listOf(samsung))),
                role.name,
            )
        }
        assertNull(rejection(TeamRole.NEWS_ANALYST, ToolRequest(TeamTool.HEADLINES, kr, listOf(samsung))))
        assertEquals(
            ToolRequestRejection.OFF_AGENDA,
            rejection(TeamRole.STOCK_ANALYST, ToolRequest(TeamTool.CHART_LEVELS, kr, listOf(samsung, Symbol("035420")))),
        )
        assertEquals(
            ToolRequestRejection.OTHER_MARKET,
            rejection(TeamRole.STOCK_ANALYST, ToolRequest(TeamTool.CHART_LEVELS, Market.US, listOf(samsung))),
        )
        // 종목을 보지 않는 도구는 종목 인자를 따지지 않는다.
        assertNull(rejection(TeamRole.RISK, ToolRequest(TeamTool.TEAM_BOOK, kr, listOf(Symbol("035420")))))

        val three =
            check(
                TeamRole.NEWS_ANALYST,
                ToolRequest(TeamTool.PRIMARY_JUDGMENTS, kr, listOf(samsung)),
                ToolRequest(TeamTool.DISCLOSURES, kr, listOf(hynix)),
                ToolRequest(TeamTool.HEADLINES, kr, listOf(samsung)),
            )
        assertEquals(listOf(null, null, ToolRequestRejection.PER_TURN_LIMIT), three.map { it.rejection })

        val capped =
            check(
                TeamRole.STOCK_ANALYST,
                ToolRequest(TeamTool.CHART_LEVELS, kr, listOf(samsung)),
                ToolRequest(TeamTool.DISCLOSURES, kr, listOf(samsung)),
                runSoFar = 29,
            )
        assertEquals(listOf(null, ToolRequestRejection.MEETING_LIMIT), capped.map { it.rejection })
        val eventCapped =
            check(
                TeamRole.STOCK_ANALYST,
                ToolRequest(TeamTool.CHART_LEVELS, kr, listOf(samsung)),
                runSoFar = 15,
                meetingBudget = MeetingBudget.EVENT,
            )
        assertEquals(ToolRequestRejection.MEETING_LIMIT, eventCapped.single().rejection)

        val ok = ToolRequest(TeamTool.CHART_LEVELS, kr, listOf(samsung))
        assertEquals(ToolRequestRejection.NO_TIME, check(TeamRole.STOCK_ANALYST, ok, followUpTime = false).single().rejection)
        assertEquals(ToolRequestRejection.POST_DISCARDED, check(TeamRole.STOCK_ANALYST, ok, postDiscarded = true).single().rejection)
        // 허용 목록 검사가 먼저다: 글이 버려져도 HEADLINES 요청은 HEADLINES_NEWS_ONLY로 남는다.
        assertEquals(
            ToolRequestRejection.HEADLINES_NEWS_ONLY,
            check(TeamRole.RISK, ToolRequest(TeamTool.HEADLINES, kr, emptyList()), postDiscarded = true).single().rejection,
        )
    }

    @Test
    fun theSameToolAndArgumentsReuseTheEarlierResultAndDoNotCountAgainstTheCap() {
        val base = ToolCallKey.of(TeamTool.CHART_LEVELS, kr, listOf(hynix, samsung))
        val checks =
            check(
                TeamRole.RISK,
                ToolRequest(TeamTool.CHART_LEVELS, kr, emptyList()),
                ToolRequest(TeamTool.TEAM_BOOK, kr, listOf(samsung)),
                seen = setOf(base, ToolCallKey.of(TeamTool.TEAM_BOOK, kr, emptyList())),
                runSoFar = 30,
            )
        assertEquals(listOf(true, true), checks.map { it.reuse })
        assertTrue(checks.none { it.runs || it.rejection != null })
        assertEquals(base, checks[0].key)

        val twice =
            check(
                TeamRole.STOCK_ANALYST,
                ToolRequest(TeamTool.CHART_LEVELS, kr, listOf(samsung)),
                ToolRequest(TeamTool.CHART_LEVELS, kr, listOf(samsung)),
            )
        assertEquals(listOf(true, false), twice.map { it.runs })
        assertEquals(listOf(false, true), twice.map { it.reuse })
    }

    @Test
    fun toolRequestsAreReadFromTheOptionalField() {
        val values =
            valid(
                TeamPrompts.POST.validate(
                    mapOf(
                        "text" to "차트를 더 본다",
                        "stances" to emptyList<Any>(),
                        "reasonCodes" to listOf("OTHER"),
                        "to" to listOf("ALL"),
                        "toolRequests" to listOf(mapOf("tool" to "CHART_LEVELS", "market" to "KR", "symbols" to listOf("005930"))),
                    ),
                ),
            )
        assertEquals(listOf(ToolRequest(TeamTool.CHART_LEVELS, kr, listOf(samsung))), MeetingChairService.parseToolRequests(values))
        assertEquals(emptyList(), MeetingChairService.parseToolRequests(postValues("말만 한다", emptyList(), listOf("ALL"))))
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
    fun aTimeReserveBeforeAFullRoundBuysNothingButAfterOneItDoes() {
        assertTrue(MeetingChairService.noNewBuy(MeetingEndReason.TIME_RESERVE, fullRounds = 0))
        assertFalse(MeetingChairService.noNewBuy(MeetingEndReason.TIME_RESERVE, fullRounds = 1))
        assertFalse(MeetingChairService.noNewBuy(MeetingEndReason.TRADER_READY, fullRounds = 1))
        assertTrue(MeetingChairService.noNewBuy(MeetingEndReason.BUDGET_ROUNDS, fullRounds = 6))
        assertTrue(MeetingChairService.noNewBuy(MeetingEndReason.BUDGET_TIME, fullRounds = 2))
        // 회의 끝 이유는 TIME_RESERVE로 남는다. 결정 응답이 늦었을 때만 BUDGET_TIME이 된다.
        assertEquals(MeetingEndReason.TIME_RESERVE, MeetingChairService.closingEnd(MeetingEndReason.TIME_RESERVE, false))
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
    fun aBudgetExceededDecisionTurnsBuysIntoHoldsSoAnEarlierBuyForTheSymbolIsNotUsed() {
        val agenda = listOf(Symbol("005930"), Symbol("000660"), Symbol("005380"))
        val d =
            MeetingChairService.parseDecision(
                decisionValues(row("005930", "buy"), row("000660", "sell"), row("005380", "hold")),
                Market.KR,
                agenda,
                budgetExceeded = true,
            ) as MeetingChairService.DecisionParse.Ok
        assertEquals(listOf(TeamAction.HOLD, TeamAction.SELL, TeamAction.HOLD), d.items.map { it.action })
        assertEquals(BigDecimal("0.0000"), d.items[0].targetWeight)
        assertEquals(1, d.droppedBuys)
    }

    @Test
    fun targetWeightIsRoundedToFourPlacesAndABuyRoundedToZeroBecomesAHold() {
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
        assertEquals(listOf("005930", "000660", "005380"), d.items.map { it.symbol.value })
        assertEquals(listOf(TeamAction.HOLD, TeamAction.BUY, TeamAction.HOLD), d.items.map { it.action })
        assertEquals(BigDecimal("0.1235"), d.items[1].targetWeight)
        assertEquals(BigDecimal("0.0000"), d.items[2].targetWeight)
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
