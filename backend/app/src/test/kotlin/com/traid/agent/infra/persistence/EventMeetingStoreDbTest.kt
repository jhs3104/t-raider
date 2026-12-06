package com.traid.agent.infra.persistence

import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.MeetingTriggerKind
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Date
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.random.Random
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** ADR-0038 5절의 기록(V47, PostgreSQL 판). */
class EventMeetingStoreDbTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var store: JdbcTeamMeetingStore

    private val cases by lazy { EventMeetingStoreCases(store, jdbc) }
    private val at: Instant by lazy { cases.sessionDate.atTime(0, 30).toInstant(ZoneOffset.UTC) }

    @Test
    fun eventMeetingsAreHeldManyTimesADayWithTheirTriggersAndDelay() = cases.eventMeetingsAreHeldManyTimesADayWithTheirTriggersAndDelay()

    @Test
    fun skippedTriggersAreRecordedWithTheirReasonAndCountAsRecorded() = cases.skippedTriggersAreRecordedWithTheirReasonAndCountAsRecorded()

    @Test
    fun theEventHistoryCountsTodaysEventMeetingsTheLastEndAndEachSubjectsLastMeeting() =
        cases.theEventHistoryCountsTodaysEventMeetingsTheLastEndAndEachSubjectsLastMeeting()

    @Test
    fun onlyMeetingsWithoutAHoldingsEventCountAsOtherMeetings() = cases.onlyMeetingsWithoutAHoldingsEventCountAsOtherMeetings()

    @Test
    fun aScheduledMeetingIsStillHeldOnceADay() {
        val m =
            TeamMeeting(
                UUID.randomUUID(),
                Market.KR,
                cases.sessionDate,
                MeetingSlot.PRE_OPEN,
                "ollama:test",
                MeetingBudget(),
                emptyList(),
                at,
            )
        store.insertMeeting(m)
        assertFailsWith<Exception> { store.insertMeeting(m.copy(id = UUID.randomUUID())) }
        assertTrue(store.held(Market.KR, cases.sessionDate, MeetingSlot.PRE_OPEN))
    }

    private fun rawMeeting(
        slot: String,
        kind: String?,
        ref: String?,
        delay: Long?,
        date: LocalDate = cases.sessionDate,
    ) = jdbc.update(
        """insert into team_meeting (id, market, session_date, slot, model_id, max_rounds, max_calls, max_duration_seconds, agenda_pool,
               started_at, trigger_kind, trigger_ref, trigger_delay_ms) values (?, 'KR', ?, ?, 'ollama:test', 4, 25, 720, '', ?, ?, ?, ?)""",
        UUID.randomUUID(),
        Date.valueOf(date),
        slot,
        Timestamp.from(at),
        kind,
        ref,
        delay,
    )

    @Test
    fun theDatabaseKeepsTriggerColumnsOnEventMeetingsOnly() {
        rawMeeting("EVENT", "NEWS", "cluster:${UUID.randomUUID()}", 1000)
        assertFailsWith<Exception> { rawMeeting("EVENT", null, null, null) }
        assertFailsWith<Exception> { rawMeeting("EVENT", "NEWS", "cluster:x", -1) }
        assertFailsWith<Exception> { rawMeeting("EVENT", "RUMOR", "cluster:x", 1) }
        assertFailsWith<Exception> { rawMeeting("MIDDAY", "NEWS", "cluster:x", 1) }
        assertFailsWith<Exception> { rawMeeting("LUNCH", null, null, null) }
    }

    /** CHECK는 NULL을 통과시키므로 사건 회의의 세 열이 모두 있어야 함을 따로 적는다. */
    @Test
    fun anEventMeetingWithANullTriggerKindRefOrDelayIsRejected() {
        val date = LocalDate.of(3600, 1, 1).plusDays(Random.nextLong(0, 36000))
        rawMeeting("EVENT", "NEWS", "cluster:${UUID.randomUUID()}", 0, date)
        assertFailsWith<Exception> { rawMeeting("EVENT", null, "cluster:x", 1000, date) }
        assertFailsWith<Exception> { rawMeeting("EVENT", "NEWS", "cluster:x", null, date) }
        assertFailsWith<Exception> { rawMeeting("EVENT", "NEWS", null, 1000, date) }
        assertFailsWith<Exception> { rawMeeting("EVENT", null, null, 1000, date) }
    }

    private fun rawTrigger(
        ref: String,
        meetingId: UUID?,
        reason: String?,
        kind: String = "NEWS",
        symbol: String? = "005930",
        indexId: String? = null,
        holding: Boolean = kind == "INDEX_MOVE" || kind == "PRICE_MOVE",
    ) = jdbc.update(
        """insert into team_meeting_trigger (id, market, kind, symbol, index_id, input_ref, input_values, observed_at, meeting_id,
               skip_reason, recorded_at, holding) values (?, 'KR', ?, ?, ?, ?, '{}'::jsonb, ?, ?, ?, ?, ?)""",
        UUID.randomUUID(),
        kind,
        symbol,
        indexId,
        ref,
        Timestamp.from(at),
        meetingId,
        reason,
        Timestamp.from(at),
        holding,
    )

    @Test
    fun aTriggerEitherOpenedAMeetingOrHasAReasonAndIsRecordedOnce() {
        val ref = "cluster:${UUID.randomUUID()}"
        rawTrigger(ref, null, "DAILY_CAP")
        assertFailsWith<Exception> { rawTrigger(ref, null, "STALE") }
        assertFailsWith<Exception> { rawTrigger("cluster:${UUID.randomUUID()}", null, null) }
        assertFailsWith<Exception> { rawTrigger("cluster:${UUID.randomUUID()}", null, "BORED") }
        assertFailsWith<Exception> { rawTrigger("index:${UUID.randomUUID()}", null, "STALE", "INDEX_MOVE", "005930", null) }
        rawTrigger("index:${UUID.randomUUID()}", null, "STALE", "INDEX_MOVE", null, "KOSPI")
        rawTrigger("cluster:${UUID.randomUUID()}", null, "OTHER_CAP")
        // 가격·지수 사건은 늘 보유 종목 사건이다(ADR-0041).
        assertFailsWith<Exception> { rawTrigger("index:${UUID.randomUUID()}", null, "STALE", "INDEX_MOVE", null, "KOSPI", holding = false) }
        val m = cases.eventMeeting(at, listOf(cases.trigger(MeetingTriggerKind.NEWS, at)))
        assertFailsWith<Exception> { rawTrigger("cluster:${UUID.randomUUID()}", m.id, "STALE") }
    }

    @Test
    fun triggerRowsRejectUpdateDeleteAndTruncate() {
        val m = cases.eventMeeting(at, listOf(cases.trigger(MeetingTriggerKind.NEWS, at, Symbol("005930"))))
        val ref = m.triggers.single().inputRef
        val ops =
            listOf<Pair<String, () -> Unit>>(
                "UPDATE" to { jdbc.update("update team_meeting_trigger set input_ref = input_ref where input_ref = ?", ref) },
                "DELETE" to { jdbc.update("delete from team_meeting_trigger where input_ref = ?", ref) },
                "TRUNCATE" to { jdbc.execute("truncate team_meeting_trigger") },
            )
        for ((op, block) in ops) {
            val e = assertFailsWith<Exception>(op) { block() }
            val messages = generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
            assertTrue(messages.contains("insert-only ($op on team_meeting_trigger)"), messages)
        }
        assertTrue(store.recordedTriggerRefs(Market.KR, listOf(ref)).contains(ref))
    }
}
