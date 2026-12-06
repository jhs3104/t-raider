package com.traid.agent.infra.persistence

import com.traid.agent.command.domain.entity.MeetingTrigger
import com.traid.agent.command.domain.entity.SkippedMeetingTrigger
import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.entity.TeamMeetingEnd
import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingEndReason
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.MeetingTriggerKind
import com.traid.agent.command.domain.vo.TriggerSkipReason
import com.traid.common.Market
import com.traid.common.Symbol
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ADR-0038 5절의 기록을 PostgreSQL 판과 H2 판에서 같게 본다. 기록은 지울 수 없어서 다른 테스트와 겹치지 않는 3500년대 날짜와
 * 새 종목 코드를 쓴다. 표 전체를 세지 않고 이 테스트가 넣은 줄만 본다.
 */
class EventMeetingStoreCases(
    private val store: JdbcTeamMeetingStore,
    private val jdbc: JdbcTemplate,
) {
    val sessionDate: LocalDate = LocalDate.of(3500, 1, 1).plusDays(Random.nextLong(0, 36000))
    private val open: Instant = sessionDate.atTime(0, 30).toInstant(ZoneOffset.UTC)
    private val held = Symbol("005930")
    private val subject = Symbol("%06d".format(Random.nextInt(0, 1_000_000)))

    fun trigger(
        kind: MeetingTriggerKind,
        at: Instant,
        symbol: Symbol? = subject,
        indexId: String? = null,
        holding: Boolean = kind == MeetingTriggerKind.PRICE_MOVE || kind == MeetingTriggerKind.INDEX_MOVE,
    ) = MeetingTrigger(
        UUID.randomUUID(),
        Market.KR,
        kind,
        symbol,
        indexId,
        "${kind.name.lowercase()}:${UUID.randomUUID()}",
        mapOf("probability" to BigDecimal("0.85")),
        at,
        holding = holding,
    )

    fun eventMeeting(
        startedAt: Instant,
        triggers: List<MeetingTrigger>,
    ): TeamMeeting =
        TeamMeeting(
            UUID.randomUUID(),
            Market.KR,
            sessionDate,
            MeetingSlot.EVENT,
            "ollama:test",
            MeetingBudget.EVENT,
            listOf(held) + triggers.mapNotNull { it.symbol },
            startedAt,
            triggers,
        ).also(store::insertMeeting)

    fun eventMeetingsAreHeldManyTimesADayWithTheirTriggersAndDelay() {
        val news = trigger(MeetingTriggerKind.NEWS, open.minus(Duration.ofMinutes(3)))
        val price = trigger(MeetingTriggerKind.PRICE_MOVE, open.minus(Duration.ofMinutes(1)), held)
        val first = eventMeeting(open, listOf(news, price))
        val second =
            eventMeeting(
                open.plus(Duration.ofMinutes(30)),
                listOf(trigger(MeetingTriggerKind.DISCLOSURE, open.plus(Duration.ofMinutes(29)))),
            )

        val rows =
            jdbc.queryForList(
                "select id, slot, trigger_kind, trigger_ref, trigger_delay_ms, max_rounds, max_calls, max_duration_seconds, " +
                    "max_tool_requests " +
                    "from team_meeting where id in (?, ?) order by started_at",
                first.id,
                second.id,
            )
        assertEquals(listOf("EVENT", "EVENT"), rows.map { it["slot"] })
        assertEquals(listOf("NEWS", "DISCLOSURE"), rows.map { it["trigger_kind"] })
        assertEquals(news.inputRef, rows[0]["trigger_ref"])
        assertEquals(listOf(180_000L, 60_000L), rows.map { (it["trigger_delay_ms"] as Number).toLong() })
        assertEquals(
            listOf(4, null, 720, 15),
            listOf(rows[0]["max_rounds"], rows[0]["max_calls"], rows[0]["max_duration_seconds"], rows[0]["max_tool_requests"]),
        )

        val triggers =
            jdbc.queryForList(
                "select kind, symbol, index_id, input_ref, meeting_id, skip_reason from team_meeting_trigger where meeting_id = ? order by observed_at",
                first.id,
            )
        assertEquals(listOf("NEWS", "PRICE_MOVE"), triggers.map { it["kind"] })
        assertEquals(listOf(subject.value, held.value), triggers.map { it["symbol"] })
        assertEquals(listOf(news.inputRef, price.inputRef), triggers.map { it["input_ref"] })
        assertTrue(triggers.all { it["skip_reason"] == null && it["index_id"] == null })
    }

    fun skippedTriggersAreRecordedWithTheirReasonAndCountAsRecorded() {
        val index = trigger(MeetingTriggerKind.INDEX_MOVE, open, null, "KOSPI")
        val late = trigger(MeetingTriggerKind.NEWS, open)
        store.insertSkippedTriggers(
            listOf(
                SkippedMeetingTrigger(index, TriggerSkipReason.DAILY_CAP, open),
                SkippedMeetingTrigger(late, TriggerSkipReason.OUTSIDE_SESSION, open),
            ),
        )
        val opened = trigger(MeetingTriggerKind.NEWS, open.minusSeconds(10), held)
        eventMeeting(open, listOf(opened))

        val rows =
            jdbc.queryForList(
                "select input_ref, index_id, symbol, meeting_id, skip_reason from team_meeting_trigger where input_ref in (?, ?) order by skip_reason",
                index.inputRef,
                late.inputRef,
            )
        assertEquals(listOf("DAILY_CAP", "OUTSIDE_SESSION"), rows.map { it["skip_reason"] })
        assertTrue(rows.all { it["meeting_id"] == null })
        assertEquals("KOSPI", rows[0]["index_id"])
        assertNull(rows[0]["symbol"])

        val unknown = "news:${UUID.randomUUID()}"
        assertEquals(
            setOf(index.inputRef, late.inputRef, opened.inputRef),
            store.recordedTriggerRefs(Market.KR, listOf(index.inputRef, late.inputRef, opened.inputRef, unknown)),
        )
        assertTrue(store.recordedTriggerRefs(Market.US, listOf(index.inputRef)).isEmpty())
        assertTrue(store.recordedTriggerRefs(Market.KR, emptyList()).isEmpty())
    }

    fun theEventHistoryCountsTodaysEventMeetingsTheLastEndAndEachSubjectsLastMeeting() {
        val first = eventMeeting(open, listOf(trigger(MeetingTriggerKind.NEWS, open)))
        store.insertEnd(TeamMeetingEnd(first.id, open.plus(Duration.ofMinutes(9)), MeetingEndReason.QUIET_ROUND, 1, 10, listOf(held)))
        val secondStart = open.plus(Duration.ofMinutes(40))
        // 끝 줄이 없는 회의(도중에 멈춤)는 시작 시각을 끝으로 본다.
        eventMeeting(secondStart, listOf(trigger(MeetingTriggerKind.DISCLOSURE, secondStart)))
        store.insertSkippedTriggers(
            listOf(
                SkippedMeetingTrigger(
                    trigger(MeetingTriggerKind.NEWS, secondStart, Symbol("777777")),
                    TriggerSkipReason.STALE,
                    secondStart,
                ),
            ),
        )

        val h = store.eventHistory(Market.KR, sessionDate, open.minus(Duration.ofHours(2)))
        assertEquals(2, h.eventMeetingsToday)
        assertEquals(2, h.otherMeetingsToday)
        assertEquals(secondStart, h.lastMeetingEndedAt)
        assertEquals(mapOf(subject.value to secondStart), h.subjectMeetingAt)

        val later = store.eventHistory(Market.KR, sessionDate, open.plus(Duration.ofMinutes(10)))
        assertEquals(2, later.eventMeetingsToday)
        assertEquals(mapOf(subject.value to secondStart), later.subjectMeetingAt)

        val none = store.eventHistory(Market.US, sessionDate, open.minus(Duration.ofHours(2)))
        assertEquals(0, none.eventMeetingsToday)
        assertNull(none.lastMeetingEndedAt)
        assertTrue(none.subjectMeetingAt.isEmpty())
    }

    /** ADR-0041: 보유 종목 사건이 하나라도 있는 회의는 보유 종목 사건 회의다. 나머지만 그 밖의 사건 회의로 센다. */
    fun onlyMeetingsWithoutAHoldingsEventCountAsOtherMeetings() {
        eventMeeting(open, listOf(trigger(MeetingTriggerKind.NEWS, open)))
        eventMeeting(
            open.plus(Duration.ofMinutes(30)),
            listOf(trigger(MeetingTriggerKind.PRICE_MOVE, open.plus(Duration.ofMinutes(30)), held)),
        )
        val at = open.plus(Duration.ofMinutes(60))
        eventMeeting(at, listOf(trigger(MeetingTriggerKind.DISCLOSURE, at), trigger(MeetingTriggerKind.NEWS, at, held, holding = true)))
        store.insertSkippedTriggers(
            listOf(SkippedMeetingTrigger(trigger(MeetingTriggerKind.NEWS, at, Symbol("777777")), TriggerSkipReason.OTHER_CAP, at)),
        )

        val h = store.eventHistory(Market.KR, sessionDate, open.minus(Duration.ofHours(2)))
        assertEquals(3, h.eventMeetingsToday)
        assertEquals(1, h.otherMeetingsToday)
        val rows =
            jdbc.queryForList(
                "select holding from team_meeting_trigger where market = 'KR' and observed_at = ? order by kind, holding",
                java.sql.Timestamp.from(at),
            )
        assertEquals(listOf(false, false, true), rows.map { it["holding"] })
    }
}
