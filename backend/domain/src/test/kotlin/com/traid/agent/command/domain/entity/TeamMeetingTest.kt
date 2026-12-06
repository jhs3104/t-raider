package com.traid.agent.command.domain.entity

import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingPhase
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.MeetingTriggerKind
import com.traid.agent.command.domain.vo.PostFields
import com.traid.agent.command.domain.vo.PostStatus
import com.traid.agent.command.domain.vo.TeamAction
import com.traid.agent.command.domain.vo.TeamDecisionItem
import com.traid.agent.command.domain.vo.TeamDecisionStatus
import com.traid.agent.command.domain.vo.TeamReasonCode
import com.traid.agent.command.domain.vo.TeamRole
import com.traid.agent.command.domain.vo.TeamTool
import com.traid.agent.command.domain.vo.ToolRequest
import com.traid.agent.command.domain.vo.ToolRequestRejection
import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TeamMeetingTest {
    private val now = Instant.parse("2026-12-07T02:30:00Z")
    private val meetingId = UUID.randomUUID()

    private fun item(
        symbol: String,
        action: TeamAction,
        market: Market = Market.KR,
    ) = TeamDecisionItem(
        market,
        Symbol(symbol),
        action,
        BigDecimal("0.5000"),
        null,
        null,
        5,
        listOf(TeamReasonCode.OTHER),
        listOf(TeamRole.TRADER),
        emptyList(),
    )

    private fun decision(
        status: TeamDecisionStatus = TeamDecisionStatus.ACCEPTED,
        reason: String? = null,
        budgetExceeded: Boolean = false,
        items: List<TeamDecisionItem> = emptyList(),
    ) = TeamDecision(
        UUID.randomUUID(),
        meetingId,
        Market.KR,
        "ollama:test",
        "team-decision-v1",
        status,
        reason,
        budgetExceeded,
        now.plusSeconds(3600),
        items,
        emptyMap(),
        emptyList(),
        null,
        "0".repeat(64),
        100,
        now,
    )

    @Test
    fun aBudgetExceededDecisionCannotHoldABuy() {
        assertFailsWith<IllegalArgumentException> {
            decision(budgetExceeded = true, items = listOf(item("005930", TeamAction.BUY)))
        }
        val d = decision(budgetExceeded = true, items = listOf(item("005930", TeamAction.SELL), item("000660", TeamAction.HOLD)))
        assertEquals(2, d.items.size)
        decision(items = listOf(item("005930", TeamAction.BUY)))
    }

    @Test
    fun aDiscardedDecisionHasAReasonAndNoItems() {
        assertFailsWith<IllegalArgumentException> {
            decision(TeamDecisionStatus.DISCARDED, "schema_invalid", items = listOf(item("005930", TeamAction.HOLD)))
        }
        assertFailsWith<IllegalArgumentException> { decision(TeamDecisionStatus.DISCARDED, null) }
        assertFailsWith<IllegalArgumentException> { decision(TeamDecisionStatus.ACCEPTED, "schema_invalid") }
        decision(TeamDecisionStatus.DISCARDED, "schema_invalid")
    }

    @Test
    fun decisionItemsAreOnePerSymbolInTheMeetingsMarket() {
        assertFailsWith<IllegalArgumentException> {
            decision(items = listOf(item("005930", TeamAction.BUY), item("005930", TeamAction.HOLD)))
        }
        assertFailsWith<IllegalArgumentException> { decision(items = listOf(item("AAPL", TeamAction.BUY, Market.US))) }
    }

    @Test
    fun aToolCallOutsideTheRolesAllowedToolsCannotBeRecorded() {
        fun call(
            role: TeamRole,
            tool: TeamTool,
        ) = MeetingToolCall(UUID.randomUUID(), meetingId, role, tool, emptyMap(), emptyList(), null, false, now)

        for (role in TeamRole.entries.filter { it != TeamRole.NEWS_ANALYST }) {
            assertFailsWith<IllegalArgumentException>(role.name) { call(role, TeamTool.HEADLINES) }
        }
        call(TeamRole.NEWS_ANALYST, TeamTool.HEADLINES)
        assertFailsWith<IllegalArgumentException> { call(TeamRole.STOCK_ANALYST, TeamTool.TEAM_BOOK) }
        assertFailsWith<IllegalArgumentException> { call(TeamRole.MARKET_ANALYST, TeamTool.CHART_LEVELS) }
        for ((role, tools) in TeamTool.allowed) tools.forEach { call(role, it) }
    }

    @Test
    fun aPostKeepsItsStatusConsistentWithItsFields() {
        fun post(
            status: PostStatus,
            fields: PostFields?,
            reason: String?,
        ) = MeetingPost(
            UUID.randomUUID(),
            meetingId,
            1,
            TeamRole.RISK,
            MeetingPhase.ROUND,
            1,
            "ollama:test",
            "team-risk-v1",
            "post-check-v1",
            status,
            fields,
            reason,
            null,
            emptyList(),
            "0".repeat(64),
            10,
            now,
        )
        val said = PostFields("집중이 크다", emptyList(), emptyList(), emptyList(), false)
        val pass = PostFields("", emptyList(), emptyList(), emptyList(), false)
        post(PostStatus.POSTED, said, null)
        post(PostStatus.PASSED, pass, null)
        post(PostStatus.DISCARDED, null, "instruction_like")
        assertFailsWith<IllegalArgumentException> { post(PostStatus.DISCARDED, null, null) }
        assertFailsWith<IllegalArgumentException> { post(PostStatus.POSTED, pass, null) }
        assertFailsWith<IllegalArgumentException> { post(PostStatus.PASSED, said, null) }
        assertFailsWith<IllegalArgumentException> { post(PostStatus.POSTED, said, "url") }
        post(PostStatus.SUPERSEDED, said, null)
        post(PostStatus.SUPERSEDED, pass, null)
        assertFailsWith<IllegalArgumentException> { post(PostStatus.SUPERSEDED, null, "url") }
    }

    @Test
    fun aToolRequestIsEitherRunOrRejectedAndARunRequestStaysInsideTheRolesTools() {
        fun request(
            role: TeamRole,
            tool: TeamTool,
            callId: UUID?,
            rejection: ToolRequestRejection?,
            reused: Boolean = false,
            seq: Int = 1,
        ) = MeetingToolRequest(
            UUID.randomUUID(),
            meetingId,
            UUID.randomUUID(),
            seq,
            role,
            ToolRequest(tool, Market.KR, listOf(Symbol("005930"))),
            callId,
            reused,
            rejection,
            now,
        )

        request(TeamRole.STOCK_ANALYST, TeamTool.CHART_LEVELS, UUID.randomUUID(), null)
        request(TeamRole.STOCK_ANALYST, TeamTool.CHART_LEVELS, UUID.randomUUID(), null, reused = true)
        request(TeamRole.RISK, TeamTool.HEADLINES, null, ToolRequestRejection.HEADLINES_NEWS_ONLY)
        assertFailsWith<IllegalArgumentException> { request(TeamRole.RISK, TeamTool.HEADLINES, UUID.randomUUID(), null) }
        assertFailsWith<IllegalArgumentException> { request(TeamRole.STOCK_ANALYST, TeamTool.CHART_LEVELS, null, null) }
        assertFailsWith<IllegalArgumentException> {
            request(TeamRole.STOCK_ANALYST, TeamTool.CHART_LEVELS, UUID.randomUUID(), ToolRequestRejection.NO_TIME)
        }
        assertFailsWith<IllegalArgumentException> {
            request(TeamRole.STOCK_ANALYST, TeamTool.CHART_LEVELS, null, ToolRequestRejection.NO_TIME, reused = true)
        }
        assertFailsWith<IllegalArgumentException> {
            request(TeamRole.STOCK_ANALYST, TeamTool.CHART_LEVELS, null, ToolRequestRejection.NO_TIME, seq = 0)
        }
        request(TeamRole.STOCK_ANALYST, TeamTool.CHART_LEVELS, null, ToolRequestRejection.SAVE_FAILED)
        request(TeamRole.STOCK_ANALYST, TeamTool.CHART_LEVELS, null, ToolRequestRejection.FOLLOW_UP)
    }

    private fun trigger(
        kind: MeetingTriggerKind,
        ago: Duration,
        symbol: String? = "000660",
        indexId: String? = null,
        market: Market = Market.KR,
    ) = MeetingTrigger(
        UUID.randomUUID(),
        market,
        kind,
        symbol?.let(::Symbol),
        indexId,
        "ref:${kind.name}",
        emptyMap(),
        now.minus(ago),
        holding = kind == MeetingTriggerKind.PRICE_MOVE || kind == MeetingTriggerKind.INDEX_MOVE,
    )

    private fun meeting(
        slot: MeetingSlot,
        triggers: List<MeetingTrigger>,
    ) = TeamMeeting(meetingId, Market.KR, LocalDate.of(2026, 12, 7), slot, "ollama:test", MeetingBudget.EVENT, emptyList(), now, triggers)

    @Test
    fun anEventMeetingKeepsItsEarliestTriggerAndTheDelayFromItToTheStart() {
        val first = trigger(MeetingTriggerKind.DISCLOSURE, Duration.ofMinutes(4))
        val m = meeting(MeetingSlot.EVENT, listOf(trigger(MeetingTriggerKind.NEWS, Duration.ofMinutes(1)), first))
        assertEquals(first, m.firstTrigger)
        assertEquals(Duration.ofMinutes(4), m.triggerDelay)
        assertEquals(null, meeting(MeetingSlot.PRE_OPEN, emptyList()).triggerDelay)
    }

    @Test
    fun onlyAnEventMeetingHasTriggersAndTheyAreFromItsMarketAndBeforeItsStart() {
        assertFailsWith<IllegalArgumentException> { meeting(MeetingSlot.EVENT, emptyList()) }
        assertFailsWith<IllegalArgumentException> {
            meeting(MeetingSlot.PRE_OPEN, listOf(trigger(MeetingTriggerKind.NEWS, Duration.ofMinutes(1))))
        }
        assertFailsWith<IllegalArgumentException> {
            meeting(MeetingSlot.EVENT, listOf(trigger(MeetingTriggerKind.NEWS, Duration.ofMinutes(1), "AAPL", market = Market.US)))
        }
        assertFailsWith<IllegalArgumentException> {
            meeting(MeetingSlot.EVENT, listOf(trigger(MeetingTriggerKind.NEWS, Duration.ofMinutes(-1))))
        }
    }

    @Test
    fun anIndexTriggerHasAnIndexAndNoSymbolAndOtherTriggersTheReverse() {
        trigger(MeetingTriggerKind.INDEX_MOVE, Duration.ZERO, null, "KOSPI")
        assertFailsWith<IllegalArgumentException> { trigger(MeetingTriggerKind.INDEX_MOVE, Duration.ZERO, "005930", "KOSPI") }
        assertFailsWith<IllegalArgumentException> { trigger(MeetingTriggerKind.PRICE_MOVE, Duration.ZERO, null, "KOSPI") }
        assertEquals("KOSPI", trigger(MeetingTriggerKind.INDEX_MOVE, Duration.ZERO, null, "KOSPI").subject)
        assertEquals("000660", trigger(MeetingTriggerKind.NEWS, Duration.ZERO).subject)
    }
}
