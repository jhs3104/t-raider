package com.traid.agent.infra.persistence

import com.traid.agent.command.domain.entity.MeetingPost
import com.traid.agent.command.domain.entity.MeetingToolCall
import com.traid.agent.command.domain.entity.MeetingToolRequest
import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.entity.TeamMeetingEnd
import com.traid.agent.command.domain.service.MeetingPostCheckService
import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingEndReason
import com.traid.agent.command.domain.vo.MeetingPhase
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.PostFields
import com.traid.agent.command.domain.vo.PostStatus
import com.traid.agent.command.domain.vo.TeamRole
import com.traid.agent.command.domain.vo.TeamTool
import com.traid.agent.command.domain.vo.ToolCallOrigin
import com.traid.agent.command.domain.vo.ToolRequest
import com.traid.agent.command.domain.vo.ToolRequestRejection
import com.traid.common.Market
import com.traid.common.Symbol
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

/**
 * ADR-0039 4절·ADR-0040의 기록(V48)을 PostgreSQL 판과 H2 판에서 같게 본다. 기록은 지울 수 없어서 다른 테스트와 겹치지 않는
 * 4000년대 날짜를 쓰고, 표 전체를 세지 않고 이 테스트가 넣은 줄만 본다.
 */
class TeamToolRequestStoreCases(
    private val store: JdbcTeamMeetingStore,
    private val jdbc: JdbcTemplate,
) {
    val sessionDate: LocalDate = LocalDate.of(4000, 1, 1).plusDays(Random.nextLong(0, 36000))
    val started: Instant = sessionDate.atTime(0, 30).toInstant(ZoneOffset.UTC)
    private val held = Symbol("005930")
    private val candidate = Symbol("000660")

    class Saved(
        val meeting: TeamMeeting,
        val first: MeetingPost,
        val second: MeetingPost,
        val base: MeetingToolCall,
        val requested: MeetingToolCall,
        val requests: List<MeetingToolRequest>,
    )

    private fun post(
        meetingId: UUID,
        seq: Int,
        status: PostStatus,
        refs: List<String>,
    ) = MeetingPost(
        UUID.randomUUID(),
        meetingId,
        seq,
        TeamRole.STOCK_ANALYST,
        MeetingPhase.ROUND,
        1,
        "ollama:test",
        "team-stock-v2",
        MeetingPostCheckService.VERSION,
        status,
        PostFields("차트를 더 본다", emptyList(), emptyList(), emptyList(), false),
        null,
        null,
        refs,
        "c".repeat(64),
        900,
        started.plusSeconds(seq.toLong()),
    )

    private fun call(
        meetingId: UUID,
        origin: ToolCallOrigin,
        symbols: List<Symbol>,
    ) = MeetingToolCall(
        UUID.randomUUID(),
        meetingId,
        TeamRole.STOCK_ANALYST,
        TeamTool.CHART_LEVELS,
        mapOf("market" to "KR", "symbols" to symbols.map { it.value }),
        symbols.map { "${it.value}@$sessionDate" },
        mapOf(symbols.first().value to mapOf("return20d" to 0.03)),
        false,
        started,
        origin,
    )

    fun save(): Saved {
        val meeting =
            TeamMeeting(
                UUID.randomUUID(),
                Market.KR,
                sessionDate,
                MeetingSlot.PRE_OPEN,
                "ollama:test",
                MeetingBudget(),
                listOf(held, candidate),
                started,
            )
        store.insertMeeting(meeting)
        val base = call(meeting.id, ToolCallOrigin.BASE, listOf(held, candidate))
        store.insertToolCall(base)
        val first = post(meeting.id, 1, PostStatus.SUPERSEDED, listOf("tool:${base.id}"))
        val requested = call(meeting.id, ToolCallOrigin.REQUEST, listOf(candidate))
        store.insertToolCall(requested)

        fun request(
            seq: Int,
            r: ToolRequest,
            callId: UUID?,
            reused: Boolean,
            rejection: ToolRequestRejection?,
        ) = MeetingToolRequest(UUID.randomUUID(), meeting.id, first.id, seq, TeamRole.STOCK_ANALYST, r, callId, reused, rejection, started)

        val requests =
            listOf(
                request(1, ToolRequest(TeamTool.CHART_LEVELS, Market.KR, listOf(candidate)), requested.id, false, null),
                request(2, ToolRequest(TeamTool.CHART_LEVELS, Market.KR, emptyList()), base.id, true, null),
                request(3, ToolRequest(TeamTool.HEADLINES, Market.KR, listOf(held)), null, false, ToolRequestRejection.PER_TURN_LIMIT),
                request(4, ToolRequest(TeamTool.DISCLOSURES, Market.KR, listOf(held)), null, false, ToolRequestRejection.SAVE_FAILED),
            )
        store.insertPostWithToolRequests(first, requests)
        val second = post(meeting.id, 2, PostStatus.POSTED, listOf("tool:${base.id}", "tool:${requested.id}"))
        store.insertPost(second)
        store.insertEnd(TeamMeetingEnd(meeting.id, started.plusSeconds(600), MeetingEndReason.TIME_RESERVE, 1, 47, listOf(held, candidate)))
        return Saved(meeting, first, second, base, requested, requests)
    }

    fun toolRequestsAreStoredWithTheirCallsAndReasons() {
        val s = save()

        val rows =
            jdbc.queryForList(
                "select post_id, seq, role, tool, market, symbols, tool_call_id, reused, reject_reason from team_meeting_tool_request " +
                    "where meeting_id = ? order by seq",
                s.meeting.id,
            )
        assertEquals(listOf(1, 2, 3, 4), rows.map { it["seq"] })
        assertEquals(List(4) { s.first.id }, rows.map { it["post_id"] })
        assertEquals(listOf("CHART_LEVELS", "CHART_LEVELS", "HEADLINES", "DISCLOSURES"), rows.map { it["tool"] })
        assertEquals(listOf("000660", "", "005930", "005930"), rows.map { it["symbols"] })
        assertEquals(listOf(s.requested.id, s.base.id, null, null), rows.map { it["tool_call_id"] })
        assertEquals(listOf(false, true, false, false), rows.map { it["reused"] })
        assertEquals(listOf(null, null, "PER_TURN_LIMIT", "SAVE_FAILED"), rows.map { it["reject_reason"] })

        val calls = jdbc.queryForList("select id, origin from team_meeting_tool_call where meeting_id = ?", s.meeting.id)
        assertEquals<Map<Any?, Any?>>(mapOf(s.base.id to "BASE", s.requested.id to "REQUEST"), calls.associate { it["id"] to it["origin"] })

        val posts = jdbc.queryForList("select seq, status from team_meeting_post where meeting_id = ? order by seq", s.meeting.id)
        assertEquals(listOf("SUPERSEDED", "POSTED"), posts.map { it["status"] })

        val end = jdbc.queryForMap("select end_reason, llm_calls, budget_exceeded from team_meeting_end where meeting_id = ?", s.meeting.id)
        assertEquals("TIME_RESERVE", end["end_reason"])
        assertEquals(47, end["llm_calls"])
        assertEquals(false, end["budget_exceeded"])

        val meeting = jdbc.queryForMap("select max_calls, max_tool_requests from team_meeting where id = ?", s.meeting.id)
        assertNull(meeting["max_calls"])
        assertEquals(30, meeting["max_tool_requests"])
    }

    /** 요청은 같은 회의의 글과 호출만 가리키고, 요청 줄 하나가 걸리면 그 글도 남지 않는다. */
    fun aPostAndItsRequestsAreSavedTogetherAndStayInsideTheirMeeting(other: Saved) {
        val s = save()
        val post = post(s.meeting.id, 3, PostStatus.POSTED, emptyList())
        val foreign =
            MeetingToolRequest(
                UUID.randomUUID(),
                s.meeting.id,
                post.id,
                1,
                TeamRole.STOCK_ANALYST,
                ToolRequest(TeamTool.CHART_LEVELS, Market.KR, listOf(held)),
                other.requested.id,
                false,
                null,
                started,
            )
        assertFails { store.insertPostWithToolRequests(post, listOf(foreign)) }
        assertEquals(0, jdbc.queryForObject("select count(*) from team_meeting_post where id = ?", Int::class.java, post.id))

        val followUp = foreign.copy(toolCallId = null, rejection = ToolRequestRejection.FOLLOW_UP)
        store.insertPostWithToolRequests(post, listOf(followUp))
        assertEquals(
            "FOLLOW_UP",
            jdbc.queryForObject("select reject_reason from team_meeting_tool_request where post_id = ?", String::class.java, post.id),
        )
        // 다른 회의의 글을 가리키는 줄도 걸린다.
        assertFails {
            jdbc.update(
                """insert into team_meeting_tool_request (id, meeting_id, post_id, seq, role, tool, market, symbols, tool_call_id, reused,
                       reject_reason, requested_at) values (?, ?, ?, 1, 'STOCK_ANALYST', 'CHART_LEVELS', 'KR', '', null, false, 'NO_TIME', ?)""",
                UUID.randomUUID(),
                s.meeting.id,
                other.second.id,
                java.sql.Timestamp.from(started),
            )
        }
    }
}
