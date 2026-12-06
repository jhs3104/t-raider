package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.entity.MeetingTrigger
import com.traid.agent.command.domain.vo.EventMeetingHistory
import com.traid.agent.command.domain.vo.EventMeetingLimits
import com.traid.agent.command.domain.vo.MeetingTriggerKind
import com.traid.agent.command.domain.vo.TriggerSkipReason
import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ADR-0038 3절의 상한: 하루 6번, 회의 사이 20분, 같은 종목 2시간, 정규장 안. ADR-0041: 그 밖의 사건은 4번까지. */
class EventMeetingServiceTest {
    private val now = Instant.parse("2026-12-07T02:30:00Z")
    private val limits = EventMeetingLimits()
    private val held = Symbol("005930")
    private val none = EventMeetingHistory(0, null, emptyMap())

    private fun news(
        symbol: String,
        ago: Duration = Duration.ofMinutes(1),
    ) = MeetingTrigger(
        UUID.randomUUID(),
        Market.KR,
        MeetingTriggerKind.NEWS,
        Symbol(symbol),
        null,
        "cluster:${UUID.randomUUID()}",
        mapOf("probability" to BigDecimal("0.85")),
        now.minus(ago),
        holding = false,
    )

    private fun index() =
        MeetingTrigger(
            UUID.randomUUID(),
            Market.KR,
            MeetingTriggerKind.INDEX_MOVE,
            null,
            "KOSPI",
            "index:KOSPI@2026-12-07:-1",
            mapOf("changeRate" to BigDecimal("-0.021")),
            now,
            holding = true,
        )

    private fun plan(
        triggers: List<MeetingTrigger>,
        history: EventMeetingHistory = none,
        inSession: Boolean = true,
        holdings: Set<Symbol> = setOf(held),
    ) = EventMeetingService.plan(triggers, history, holdings, now, inSession, limits)

    private fun reasons(p: EventMeetingService.Plan) = p.skipped.map { it.second }

    @Test
    fun eventsInSessionWithNoMeetingBeforeOpenOneMeeting() {
        val a = news("000660", Duration.ofMinutes(5))
        val b = news("035420")
        val p = plan(listOf(b, a))
        assertEquals(listOf(a, b), p.open)
        assertTrue(p.skipped.isEmpty() && p.waiting.isEmpty())
    }

    @Test
    fun outsideTheRegularSessionNoEventOpensAMeetingAndEachIsRecorded() {
        val p = plan(listOf(news("000660"), index()), inSession = false)
        assertTrue(p.open.isEmpty())
        assertEquals(listOf(TriggerSkipReason.OUTSIDE_SESSION, TriggerSkipReason.OUTSIDE_SESSION), reasons(p))
    }

    @Test
    fun atMostSixEventMeetingsADay() {
        val five = plan(listOf(news("000660")), EventMeetingHistory(5, null, emptyMap()))
        assertEquals(1, five.open.size)
        val six = plan(listOf(news("000660")), EventMeetingHistory(6, null, emptyMap()))
        assertTrue(six.open.isEmpty())
        assertEquals(listOf(TriggerSkipReason.DAILY_CAP), reasons(six))
    }

    /** ADR-0041: 그 밖의 사건 회의가 4번 열린 날에도 보유 종목 사건은 6번까지 회의를 연다. */
    @Test
    fun afterFourOtherMeetingsHoldingsEventsStillOpenMeetingsUpToSix() {
        val four = EventMeetingHistory(4, null, emptyMap(), otherMeetingsToday = 4)
        val holdingNews = news(held.value)
        val p = plan(listOf(holdingNews, index()), four)
        assertEquals(2, p.open.size)
        assertTrue(p.open.all { it.holding })
        assertTrue(p.skipped.isEmpty())

        val five = EventMeetingHistory(5, null, emptyMap(), otherMeetingsToday = 4)
        assertEquals(1, plan(listOf(index()), five).open.size)
        val six = EventMeetingHistory(6, null, emptyMap(), otherMeetingsToday = 4)
        assertEquals(listOf(TriggerSkipReason.DAILY_CAP), reasons(plan(listOf(index()), six)))
    }

    /** ADR-0041: 그 밖의 사건은 5번째 회의부터 OTHER_CAP으로 열지 않는다. 같이 온 보유 종목 사건은 연다. */
    @Test
    fun theFifthOtherEventMeetingIsRecordedAsOtherCap() {
        val three = EventMeetingHistory(3, null, emptyMap(), otherMeetingsToday = 3)
        val other = news("000660")
        assertEquals(listOf(other.copy(holding = false)), plan(listOf(other), three).open)

        val four = EventMeetingHistory(4, null, emptyMap(), otherMeetingsToday = 4)
        val blocked = plan(listOf(other), four)
        assertTrue(blocked.open.isEmpty())
        assertEquals(listOf(TriggerSkipReason.OTHER_CAP), reasons(blocked))

        val holdingNews = news(held.value, Duration.ofMinutes(2))
        val mixed = plan(listOf(other, holdingNews), four)
        assertEquals(listOf(held), mixed.open.map { it.symbol })
        assertEquals(listOf(other.inputRef to TriggerSkipReason.OTHER_CAP), mixed.skipped.map { it.first.inputRef to it.second })
    }

    /** ADR-0041: 보유 종목 사건은 TEAM 보유 종목의 급등락, 지수 급등락, 보유 종목에 대한 공시·뉴스다. */
    @Test
    fun holdingsEventsAreMovesAndNewsAboutTeamHoldings() {
        val p = plan(listOf(news("000660", Duration.ofMinutes(3)), news(held.value, Duration.ofMinutes(2)), index()))
        assertEquals(listOf(false, true, true), p.open.map { it.holding })
        assertTrue(EventMeetingService.isHoldingsMeeting(p.open), "a mixed meeting counts as a holdings meeting")
        assertTrue(!EventMeetingService.isHoldingsMeeting(plan(listOf(news("000660"))).open))
    }

    @Test
    fun eventsWithinTwentyMinutesOfTheLastMeetingWaitAndAreGatheredIntoTheNextOne() {
        val a = news("000660", Duration.ofMinutes(10))
        val b = news("035420", Duration.ofMinutes(3))
        val waiting = plan(listOf(a, b), EventMeetingHistory(1, now.minus(Duration.ofMinutes(19)), emptyMap()))
        assertTrue(waiting.open.isEmpty() && waiting.skipped.isEmpty())
        assertEquals(setOf(a, b), waiting.waiting.toSet())

        val opened = plan(listOf(a, b), EventMeetingHistory(1, now.minus(Duration.ofMinutes(20)), emptyMap()))
        assertEquals(listOf(a, b), opened.open)
    }

    @Test
    fun theSameSymbolOpensAMeetingOnlyOnceInTwoHours() {
        val e = news("000660")
        val recent = plan(listOf(e), EventMeetingHistory(1, null, mapOf("000660" to now.minus(Duration.ofMinutes(119)))))
        assertTrue(recent.open.isEmpty())
        assertEquals(listOf(TriggerSkipReason.SUBJECT_COOLDOWN), reasons(recent))

        val later = plan(listOf(e), EventMeetingHistory(1, null, mapOf("000660" to now.minus(Duration.ofHours(2)))))
        assertEquals(listOf(e), later.open)
    }

    @Test
    fun anOldEventIsRecordedAsStaleInsteadOfOpeningAMeeting() {
        val p = plan(listOf(news("000660", Duration.ofMinutes(61))))
        assertTrue(p.open.isEmpty())
        assertEquals(listOf(TriggerSkipReason.STALE), reasons(p))
    }

    @Test
    fun anIndexMoveWithNoTeamHoldingsHasNoAgenda() {
        val p = plan(listOf(index()), holdings = emptySet())
        assertTrue(p.open.isEmpty())
        assertEquals(listOf(TriggerSkipReason.NO_HOLDINGS), reasons(p))
        assertEquals(1, plan(listOf(index())).open.size)
    }

    @Test
    fun aMeetingTakesAtMostFiveEventSymbolsAndTheRestWait() {
        val events = (1..6).map { news("00000$it", Duration.ofMinutes(10L - it)) }
        val p = plan(events)
        assertEquals(events.take(5), p.open)
        assertEquals(listOf(events[5]), p.waiting)
    }

    @Test
    fun movesCountInStepsOfTheThreshold() {
        val step = BigDecimal("0.05")
        assertEquals(0, EventMeetingService.moveBand(BigDecimal("0.0499"), step))
        assertEquals(1, EventMeetingService.moveBand(BigDecimal("0.05"), step))
        assertEquals(-1, EventMeetingService.moveBand(BigDecimal("-0.05"), step))
        assertEquals(2, EventMeetingService.moveBand(BigDecimal("0.12"), step))
        assertEquals(-1, EventMeetingService.moveBand(BigDecimal("-0.021"), BigDecimal("0.02")))
        assertEquals(0, EventMeetingService.moveBand(BigDecimal("0.0199"), BigDecimal("0.02")))
    }
}
