package com.traid.agent.infra.persistence

import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.util.UUID
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** ADR-0039 4절·ADR-0040의 기록(V48, PostgreSQL 판). */
class TeamToolRequestStoreDbTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var store: JdbcTeamMeetingStore

    private val cases by lazy { TeamToolRequestStoreCases(store, jdbc) }

    @Test
    fun toolRequestsAreStoredWithTheirCallsAndReasons() = cases.toolRequestsAreStoredWithTheirCallsAndReasons()

    @Test
    fun aPostAndItsRequestsAreSavedTogetherAndStayInsideTheirMeeting() =
        cases.aPostAndItsRequestsAreSavedTogetherAndStayInsideTheirMeeting(TeamToolRequestStoreCases(store, jdbc).save())

    @Test
    fun toolRequestsAreInsertOnly() {
        val s = cases.save()
        val id = s.requests.first().id
        assertRefused("UPDATE") { jdbc.update("update team_meeting_tool_request set reused = reused where id = ?", id) }
        assertRefused("DELETE") { jdbc.update("delete from team_meeting_tool_request where id = ?", id) }
        assertRefused("TRUNCATE") { jdbc.execute("truncate team_meeting_tool_request") }
        assertTrue(jdbc.queryForObject("select count(*) from team_meeting_tool_request where id = ?", Int::class.java, id)!! == 1)
    }

    @Test
    fun theDatabaseKeepsRequestOutcomesAndHeadlinesWithTheNewsAnalyst() {
        val s = cases.save()

        fun insert(
            role: String,
            tool: String,
            callId: UUID?,
            reused: Boolean,
            reason: String?,
            seq: Int,
        ) = jdbc.update(
            """insert into team_meeting_tool_request (id, meeting_id, post_id, seq, role, tool, market, symbols, tool_call_id, reused,
                   reject_reason, requested_at) values (?, ?, ?, ?, ?, ?, 'KR', '', ?, ?, ?, ?)""",
            UUID.randomUUID(),
            s.meeting.id,
            s.second.id,
            seq,
            role,
            tool,
            callId,
            reused,
            reason,
            Timestamp.from(cases.started),
        )

        insert("RISK", "HEADLINES", null, false, "HEADLINES_NEWS_ONLY", 1)
        insert("STOCK_ANALYST", "CHART_LEVELS", null, false, "SAVE_FAILED", 8)
        insert("STOCK_ANALYST", "CHART_LEVELS", null, false, "FOLLOW_UP", 9)
        // 실행한 HEADLINES는 뉴스 역할만 갖는다.
        assertFailsWith<Exception> { insert("RISK", "HEADLINES", s.requested.id, false, null, 2) }
        // 실행과 거절은 둘 중 하나다.
        assertFailsWith<Exception> { insert("STOCK_ANALYST", "CHART_LEVELS", null, false, null, 3) }
        assertFailsWith<Exception> { insert("STOCK_ANALYST", "CHART_LEVELS", s.requested.id, false, "NO_TIME", 4) }
        assertFailsWith<Exception> { insert("STOCK_ANALYST", "CHART_LEVELS", null, true, "NO_TIME", 5) }
        assertFailsWith<Exception> { insert("STOCK_ANALYST", "CHART_LEVELS", null, false, "BECAUSE", 6) }
        assertFailsWith<Exception> { insert("STOCK_ANALYST", "WEB_SEARCH", null, false, "NOT_ALLOWED", 7) }
        // 같은 글의 같은 순서는 한 번만.
        assertFailsWith<Exception> { insert("RISK", "HEADLINES", null, false, "HEADLINES_NEWS_ONLY", 1) }
    }

    @Test
    fun theNewEndReasonPostStatusAndOriginAreTheOnlyNewValues() {
        val s = cases.save()

        fun meeting(
            slot: String,
            maxToolRequests: Int,
        ): UUID =
            UUID.randomUUID().also {
                jdbc.update(
                    """insert into team_meeting (id, market, session_date, slot, model_id, max_rounds, max_tool_requests, max_duration_seconds,
                           agenda_pool, started_at) values (?, 'KR', ?, ?, 'ollama:test', 6, ?, 1200, '', ?)""",
                    it,
                    java.sql.Date.valueOf(cases.sessionDate),
                    slot,
                    maxToolRequests,
                    Timestamp.from(cases.started),
                )
            }

        fun end(
            meetingId: UUID,
            reason: String,
        ) = jdbc.update(
            """insert into team_meeting_end (meeting_id, ended_at, end_reason, rounds, llm_calls, budget_exceeded, agenda)
               values (?, ?, ?, 1, 60, false, '')""",
            meetingId,
            Timestamp.from(cases.started),
            reason,
        )

        val midday = meeting("MIDDAY", 30)
        assertFailsWith<Exception> { meeting("PRE_CLOSE", 31) }
        assertFailsWith<Exception> { end(midday, "CALLS_LEFT") }
        end(midday, "TIME_RESERVE")
        assertFailsWith<Exception> {
            jdbc.update(
                """insert into team_meeting_tool_call (id, meeting_id, role, tool, input, result_ids, result_snapshot, failed, called_at, origin)
                   values (?, ?, 'STOCK_ANALYST', 'CHART_LEVELS', '{}'::jsonb, '[]'::jsonb, null, false, now(), 'AGENT')""",
                UUID.randomUUID(),
                s.meeting.id,
            )
        }
    }

    private fun assertRefused(
        op: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<Exception>(op) { block() }
        val messages = generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
        assertTrue(messages.contains("insert-only ($op on team_meeting_tool_request)"), messages)
    }
}
