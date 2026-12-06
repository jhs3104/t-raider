package com.traid.agent.infra.persistence

import com.traid.agent.command.domain.entity.MeetingPost
import com.traid.agent.command.domain.entity.MeetingToolCall
import com.traid.agent.command.domain.entity.TeamDecision
import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.entity.TeamMeetingEnd
import com.traid.agent.command.domain.service.MeetingPostCheckService
import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingEndReason
import com.traid.agent.command.domain.vo.MeetingPhase
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.PostFields
import com.traid.agent.command.domain.vo.PostStatus
import com.traid.agent.command.domain.vo.Stance
import com.traid.agent.command.domain.vo.SymbolStance
import com.traid.agent.command.domain.vo.TeamAction
import com.traid.agent.command.domain.vo.TeamDecisionItem
import com.traid.agent.command.domain.vo.TeamDecisionStatus
import com.traid.agent.command.domain.vo.TeamReasonCode
import com.traid.agent.command.domain.vo.TeamRole
import com.traid.agent.command.domain.vo.TeamTool
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 회의 기록은 트리거로 지울 수 없어서 테스트마다 새 ID와 지난 날짜의 회의 때를 쓴다.
 * 결정의 유효 기간도 지난 시각이라서 trading_team_decision_v를 읽는 다른 테스트와 섞이지 않는다.
 */
class JdbcTeamMeetingStoreDbTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var store: JdbcTeamMeetingStore

    private val sessionDate: LocalDate = LocalDate.of(1990, 1, 1).plusDays(Random.nextLong(0, 9000))
    private val started: Instant = sessionDate.atTime(2, 30).toInstant(ZoneOffset.UTC)
    private val held = Symbol("005930")
    private val candidate = Symbol("000660")

    private class Saved(
        val meeting: TeamMeeting,
        val posts: List<MeetingPost>,
        val calls: List<MeetingToolCall>,
        val accepted: TeamDecision,
        val discarded: TeamDecision,
    )

    private fun post(
        meetingId: UUID,
        seq: Int,
        role: TeamRole,
        status: PostStatus,
        fields: PostFields?,
        reason: String? = null,
        refs: List<String> = emptyList(),
    ) = MeetingPost(
        UUID.randomUUID(),
        meetingId,
        seq,
        role,
        if (seq <= 2) MeetingPhase.BRIEFING else MeetingPhase.ROUND,
        if (seq <= 2) 0 else 1,
        "ollama:test",
        "team-${role.name.lowercase()}-v1",
        MeetingPostCheckService.VERSION,
        status,
        fields,
        reason,
        if (status == PostStatus.DISCARDED) "지금 사라" else null,
        refs,
        "a".repeat(64),
        1200,
        started.plusSeconds(seq.toLong()),
    )

    private fun item(
        symbol: Symbol,
        action: TeamAction,
        weight: String,
    ) = TeamDecisionItem(
        Market.KR,
        symbol,
        action,
        BigDecimal(weight),
        if (action == TeamAction.BUY) BigDecimal("190000") else null,
        null,
        5,
        listOf(TeamReasonCode.CHART_BREAKOUT, TeamReasonCode.NEWS_POSITIVE),
        listOf(TeamRole.STOCK_ANALYST, TeamRole.NEWS_ANALYST),
        listOf(TeamRole.RISK),
    )

    private fun decision(
        meetingId: UUID,
        status: TeamDecisionStatus,
        items: List<TeamDecisionItem>,
        refs: List<String>,
    ) = TeamDecision(
        UUID.randomUUID(),
        meetingId,
        Market.KR,
        "ollama:test",
        "team-decision-v1",
        status,
        if (status == TeamDecisionStatus.DISCARDED) "schema_invalid" else null,
        false,
        started.plus(Duration.ofHours(4)),
        items,
        if (status == TeamDecisionStatus.ACCEPTED) mapOf("decisions" to listOf(mapOf("symbol" to candidate.value))) else emptyMap(),
        refs,
        if (status == TeamDecisionStatus.DISCARDED) "{\"decisions\":[{}]}" else null,
        "b".repeat(64),
        3000,
        started.plusSeconds(600),
    )

    private fun saveMeeting(slot: MeetingSlot = MeetingSlot.MIDDAY): Saved {
        val meeting =
            TeamMeeting(UUID.randomUUID(), Market.KR, sessionDate, slot, "ollama:test", MeetingBudget(), listOf(held, candidate), started)
        store.insertMeeting(meeting)
        val calls =
            listOf(
                MeetingToolCall(
                    UUID.randomUUID(),
                    meeting.id,
                    TeamRole.TRADER,
                    TeamTool.TEAM_BOOK,
                    mapOf("market" to "KR", "symbols" to listOf(held.value)),
                    listOf("TEAM:${held.value}"),
                    mapOf("positions" to listOf(mapOf("symbol" to held.value, "quantity" to 3))),
                    false,
                    started,
                ),
                MeetingToolCall(
                    UUID.randomUUID(),
                    meeting.id,
                    TeamRole.NEWS_ANALYST,
                    TeamTool.HEADLINES,
                    mapOf("market" to "KR"),
                    listOf(UUID.randomUUID().toString()),
                    null,
                    false,
                    started,
                ),
            )
        calls.forEach(store::insertToolCall)
        val said =
            PostFields(
                "차트가 좋다",
                listOf(SymbolStance(candidate, Stance.POSITIVE, BigDecimal("0.7"))),
                listOf(TeamReasonCode.CHART_BREAKOUT),
                emptyList(),
                false,
            )
        val first = post(meeting.id, 1, TeamRole.STOCK_ANALYST, PostStatus.POSTED, said)
        val posts =
            listOf(
                first,
                post(meeting.id, 2, TeamRole.MARKET_ANALYST, PostStatus.DISCARDED, null, "instruction_like"),
                post(
                    meeting.id,
                    3,
                    TeamRole.TRADER,
                    PostStatus.PASSED,
                    PostFields("", emptyList(), emptyList(), listOf(TeamRole.RISK), true),
                    refs = listOf("tool:${calls[0].id}", "post:${first.id}"),
                ),
            )
        posts.forEach(store::insertPost)
        val refs = listOf("tool:${calls[0].id}", "post:${first.id}")
        val accepted =
            decision(
                meeting.id,
                TeamDecisionStatus.ACCEPTED,
                listOf(item(candidate, TeamAction.BUY, "0.5000"), item(held, TeamAction.HOLD, "0.1235")),
                refs,
            )
        val discarded = decision(meeting.id, TeamDecisionStatus.DISCARDED, emptyList(), refs)
        store.insertDecision(accepted)
        store.insertDecision(discarded)
        store.insertEnd(TeamMeetingEnd(meeting.id, started.plusSeconds(700), MeetingEndReason.TRADER_READY, 1, 11, listOf(held, candidate)))
        return Saved(meeting, posts, calls, accepted, discarded)
    }

    @Test
    fun aMeetingIsStoredWithItsPostsToolCallsDecisionsAndEnd() {
        val s = saveMeeting()
        val id = s.meeting.id

        assertTrue(store.held(Market.KR, sessionDate, MeetingSlot.MIDDAY))
        assertFalse(store.held(Market.KR, sessionDate, MeetingSlot.PRE_CLOSE))
        assertFalse(store.held(Market.US, sessionDate, MeetingSlot.MIDDAY))
        // 같은 시장·매매일·회의 때는 한 번만 연다.
        assertFailsWith<Exception> { store.insertMeeting(s.meeting.copy(id = UUID.randomUUID())) }

        val meeting = jdbc.queryForMap("select * from team_meeting where id = ?", id)
        assertEquals("005930,000660", meeting["agenda_pool"])
        // ADR-0040: 호출 수 상한이 없어 max_calls는 비고, 도구 요청 실행 상한을 남긴다.
        assertEquals(
            listOf(6, null, 1200, 30),
            listOf(meeting["max_rounds"], meeting["max_calls"], meeting["max_duration_seconds"], meeting["max_tool_requests"]),
        )

        val posts =
            jdbc.queryForList(
                """select seq, role, status, text, discard_reason, check_version, raw_excerpt, fields::text as fields,
                          fields->>'readyToDecide' as ready, input_refs::text as refs
                   from team_meeting_post where meeting_id = ? order by seq""",
                id,
            )
        assertEquals(listOf("POSTED", "DISCARDED", "PASSED"), posts.map { it["status"] })
        assertEquals(listOf("차트가 좋다", null, ""), posts.map { it["text"] })
        assertEquals(listOf(null, "instruction_like", null), posts.map { it["discard_reason"] })
        assertTrue(posts.all { it["check_version"] == MeetingPostCheckService.VERSION })
        assertNull(posts[1]["fields"])
        assertEquals("지금 사라", posts[1]["raw_excerpt"])
        assertEquals(listOf("false", null, "true"), posts.map { it["ready"] })
        assertTrue((posts[0]["fields"] as String).contains("\"POSITIVE\""))
        assertTrue((posts[2]["refs"] as String).contains("post:${s.posts[0].id}"))

        val calls =
            jdbc.queryForList(
                "select role, tool, result_snapshot::text as snapshot, result_ids::text as ids from team_meeting_tool_call where meeting_id = ? order by tool desc",
                id,
            )
        assertEquals(listOf("TEAM_BOOK", "HEADLINES"), calls.map { it["tool"] })
        assertTrue((calls[0]["snapshot"] as String).contains("005930"))
        assertNull(calls[1]["snapshot"])

        val decisions =
            jdbc.queryForList(
                "select id, status, discard_reason, budget_exceeded, input_refs::text as refs from team_decision where meeting_id = ? order by status",
                id,
            )
        assertEquals(listOf("ACCEPTED", "DISCARDED"), decisions.map { it["status"] })
        assertEquals(listOf(null, "schema_invalid"), decisions.map { it["discard_reason"] })
        assertTrue((decisions[0]["refs"] as String).contains("tool:${s.calls[0].id}"))

        val items =
            jdbc.queryForList(
                "select decision_id, seq, symbol, action, target_weight, stop_price, reason_codes, supporters, opposers from team_decision_item where decision_id in (?, ?) order by seq",
                s.accepted.id,
                s.discarded.id,
            )
        assertEquals(listOf(s.accepted.id, s.accepted.id), items.map { it["decision_id"] })
        assertEquals(listOf("000660" to "BUY", "005930" to "HOLD"), items.map { it["symbol"] to it["action"] })
        assertEquals(listOf(BigDecimal("0.5000"), BigDecimal("0.1235")), items.map { it["target_weight"] })
        assertEquals("CHART_BREAKOUT,NEWS_POSITIVE", items[0]["reason_codes"])
        assertEquals("STOCK_ANALYST,NEWS_ANALYST", items[0]["supporters"])
        assertEquals("RISK", items[0]["opposers"])

        val end =
            jdbc.queryForMap(
                "select end_reason, rounds, llm_calls, budget_exceeded, agenda from team_meeting_end where meeting_id = ?",
                id,
            )
        assertEquals("TRADER_READY", end["end_reason"])
        assertEquals(false, end["budget_exceeded"])
        assertEquals("005930,000660", end["agenda"])
    }

    @Test
    fun theDatabaseKeepsHeadlinesWithTheNewsAnalyst() {
        val s = saveMeeting(MeetingSlot.PRE_OPEN)
        assertFailsWith<Exception> {
            jdbc.update(
                """insert into team_meeting_tool_call (id, meeting_id, role, tool, input, result_ids, result_snapshot, failed, called_at)
                   values (?, ?, 'RISK', 'HEADLINES', '{}'::jsonb, '[]'::jsonb, null, false, now())""",
                UUID.randomUUID(),
                s.meeting.id,
            )
        }
    }

    @Test
    fun everyTeamMeetingTableRejectsUpdateDeleteAndTruncate() {
        val s = saveMeeting(MeetingSlot.PRE_CLOSE)
        val rows =
            mapOf(
                "team_meeting" to ("id" to s.meeting.id),
                "team_meeting_end" to ("meeting_id" to s.meeting.id),
                "team_meeting_post" to ("id" to s.posts[0].id),
                "team_meeting_tool_call" to ("id" to s.calls[0].id),
                "team_decision" to ("id" to s.accepted.id),
                "team_decision_item" to ("decision_id" to s.accepted.id),
            )
        for ((table, key) in rows) {
            val (column, value) = key
            assertRefused("UPDATE", table) { jdbc.update("update $table set $column = $column where $column = ?", value) }
            assertRefused("DELETE", table) { jdbc.update("delete from $table where $column = ?", value) }
            assertTrue(jdbc.queryForObject("select count(*) from $table where $column = ?", Int::class.java, value)!! > 0, table)
        }
        // 다른 표가 참조하는 표는 참조하는 표와 같이 비워야 외래 키 검사를 지나 트리거에 닿는다. 앞에 쓴 표의 트리거가 먼저 거절한다.
        val truncates =
            listOf(
                "team_meeting_end" to "team_meeting_end",
                "team_meeting_post" to "team_meeting_post, team_meeting_tool_request",
                "team_meeting_tool_call" to "team_meeting_tool_call, team_meeting_tool_request",
                "team_decision_item" to "team_decision_item",
                "team_decision" to "team_decision, team_decision_item",
                "team_meeting" to
                    "team_meeting, team_meeting_end, team_meeting_post, team_meeting_tool_call, team_decision, team_decision_item, " +
                    "team_meeting_trigger, team_meeting_tool_request",
            )
        for ((table, statement) in truncates) {
            assertRefused("TRUNCATE", table) { jdbc.execute("truncate $statement") }
        }
        assertTrue(store.held(Market.KR, sessionDate, MeetingSlot.PRE_CLOSE))
    }

    private fun assertRefused(
        op: String,
        table: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<Exception>("$op on $table") { block() }
        val messages = generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
        assertTrue(messages.contains("insert-only ($op on $table)"), messages)
    }
}
