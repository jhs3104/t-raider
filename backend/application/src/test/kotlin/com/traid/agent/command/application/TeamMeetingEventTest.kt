package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.entity.MeetingPost
import com.traid.agent.command.domain.entity.MeetingToolCall
import com.traid.agent.command.domain.entity.MeetingToolRequest
import com.traid.agent.command.domain.entity.SkippedMeetingTrigger
import com.traid.agent.command.domain.entity.TeamDecision
import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.entity.TeamMeetingEnd
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.repository.TeamMeetingRepository
import com.traid.agent.command.domain.vo.DisclosureAssessment
import com.traid.agent.command.domain.vo.DisclosureCategory
import com.traid.agent.command.domain.vo.EventMeetingHistory
import com.traid.agent.command.domain.vo.Impact
import com.traid.agent.command.domain.vo.Materiality
import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.MeetingTriggerKind
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.TriggerSkipReason
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.CandlePageView
import com.traid.market.query.CandleView
import com.traid.market.query.IndexConstituentQuery
import com.traid.market.query.IndexMemberView
import com.traid.market.query.IndexQuoteView
import com.traid.market.query.MarketQuery
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import com.traid.testsupport.MutableClock
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.PositionView
import com.traid.trading.query.TradingQuery
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 사건 회의(ADR-0038)를 가짜 조회와 가짜 LLM, 고정 시계로 돌린다. 실제 Ollama와 외부 서비스를 부르지 않는다.
 * 2026-12-07(월) 국내 정규장은 00:00Z~06:30Z다.
 */
class TeamMeetingEventTest {
    private val sessionDate = LocalDate.of(2026, 12, 7)
    private val now = Instant.parse("2026-12-07T02:30:00Z")
    private val clock = MutableClock(now)
    private val held = Symbol("005930")
    private val member = Symbol("000660")
    private val outsider = Symbol("999999")

    // --- 가짜 조회 ---

    private val disclosures = mutableListOf<AgentMessage>()
    private val newsClusters = mutableListOf<EventClusterView>()
    private val judgments = mutableMapOf<UUID, MutableList<JudgmentView>>()
    private val positions = mutableListOf<PositionView>()
    private val disclosureClusters = mutableListOf<EventClusterView>()
    private val bars = mutableMapOf<Symbol, List<CandleView>>()
    private val candleCalls = mutableListOf<Pair<Symbol, Int>>()
    private var candlesFail = false
    private val board = mutableListOf<IndexQuoteView>()

    private val messages =
        object : AgentMessageRepository by mockk() {
            override fun disclosuresSince(since: Instant) = disclosures.filter { it.createdAt.isAfter(since) }
        }

    private val clusters =
        object : EventClusterQuery by mockk() {
            override fun openedSince(
                since: Instant,
                kind: ClusterKindView?,
                marketWide: Boolean?,
            ) = newsClusters.filter { !it.createdAt.isBefore(since) && (kind == null || it.kind == kind) }

            override fun clusters(ids: Collection<UUID>) = (newsClusters + disclosureClusters).filter { it.id in ids }
        }

    private val judgmentQuery =
        object : JudgmentQuery by mockk() {
            override fun primaryModelId() = PRIMARY

            override fun forArticles(ids: Collection<UUID>) = ids.associateWith { judgments[it].orEmpty() }
        }

    private val market =
        object : MarketQuery by mockk() {
            override fun indexBoard() = board.toList()

            override fun instrumentCandlePage(
                symbol: Symbol,
                interval: String,
                count: Int,
                before: Instant?,
            ): CandlePageView {
                assertEquals("1d", interval)
                candleCalls += symbol to count
                if (candlesFail) error("toss down")
                return CandlePageView(bars[symbol].orEmpty(), null)
            }
        }

    private val trading =
        object : TradingQuery by mockk() {
            override fun positions(book: PaperBookView) = if (book == PaperBookView.TEAM) positions.toList() else emptyList()
        }

    private val index =
        object : IndexConstituentQuery by mockk() {
            override fun tradableMembers() =
                listOf(IndexMemberView("KOSPI200", Market.KR, held, "삼성전자"), IndexMemberView("KOSPI200", Market.KR, member, "SK하이닉스"))
        }

    // --- 가짜 LLM과 기록 ---

    /** 모든 호출에 답하지 못한다: 글은 버려지고 한 라운드 만에 조용히 끝난다. [during]은 호출 중에 할 일이다. */
    private inner class SilentLlm : AgentLlm {
        var calls = 0
        var during: () -> Unit = {}
        override val modelId = "ollama:test"
        override val enabled = true

        override fun chat(request: LlmRequest): LlmReply {
            calls++
            during()
            clock.now = clock.now.plusSeconds(10)
            return LlmReply.Failed(RejectionReason.UNREACHABLE, 5)
        }
    }

    private class MemoryMeetings : TeamMeetingRepository {
        val meetings = mutableListOf<TeamMeeting>()
        val ends = mutableListOf<TeamMeetingEnd>()
        val decisions = mutableListOf<TeamDecision>()
        val skipped = mutableListOf<SkippedMeetingTrigger>()

        override fun insertMeeting(meeting: TeamMeeting) {
            meetings += meeting
        }

        override fun insertPost(post: MeetingPost) = Unit

        override fun insertToolCall(call: MeetingToolCall) = Unit

        override fun insertPostWithToolRequests(
            post: MeetingPost,
            requests: List<MeetingToolRequest>,
        ) = Unit

        override fun insertDecision(decision: TeamDecision) {
            decisions += decision
        }

        override fun insertEnd(end: TeamMeetingEnd) {
            ends += end
        }

        override fun held(
            market: Market,
            sessionDate: LocalDate,
            slot: MeetingSlot,
        ) = meetings.any { it.market == market && it.sessionDate == sessionDate && it.slot == slot }

        override fun insertSkippedTriggers(skipped: List<SkippedMeetingTrigger>) {
            this.skipped += skipped
        }

        override fun recordedTriggerRefs(
            market: Market,
            inputRefs: Collection<String>,
        ): Set<String> {
            val recorded =
                meetings.filter { it.market == market }.flatMap { m -> m.triggers.map { it.inputRef } } +
                    skipped.filter { it.trigger.market == market }.map { it.trigger.inputRef }
            return inputRefs.filter { it in recorded }.toSet()
        }

        override fun eventHistory(
            market: Market,
            sessionDate: LocalDate,
            since: Instant,
        ): EventMeetingHistory {
            val recent = meetings.filter { it.market == market && it.sessionDate == sessionDate && !it.startedAt.isBefore(since) }
            val today = meetings.filter { it.market == market && it.sessionDate == sessionDate && it.slot == MeetingSlot.EVENT }
            return EventMeetingHistory(
                today.size,
                recent.maxOfOrNull { m -> ends.firstOrNull { it.meetingId == m.id }?.endedAt ?: m.startedAt },
                recent
                    .flatMap { m -> m.triggers.map { it.subject to m.startedAt } }
                    .groupBy({ it.first }, { it.second })
                    .mapValues { (_, v) -> v.max() },
                today.count { m -> m.triggers.none { it.holding } },
            )
        }
    }

    private val llm = SilentLlm()
    private val meetings = MemoryMeetings()

    private fun useCase(settings: TeamMeetingSettings = TeamMeetingSettings(enabled = true)): TeamMeetingUseCase {
        val tools = TeamMeetingTools(market, clusters, judgmentQuery, mockk(), trading, messages)
        val chair = MeetingChair(llm, tools, meetings, clock, MeetingBudget(), MeetingBudget.EVENT) { _, _ -> true }
        val scanner =
            MeetingTriggerScanner(messages, clusters, judgmentQuery, market, settings.eventLimits, settings.eventLookback)
        return TeamMeetingUseCase(
            chair,
            meetings,
            llm,
            trading,
            index,
            clusters,
            scanner,
            MarketCalendar.WEEKDAYS,
            settings,
            clock,
        )
    }

    private val service by lazy { useCase() }

    private fun eventRuns() = service.runDue().filter { it.slot == MeetingSlot.EVENT }

    // --- 사건 재료 ---

    private fun disclosure(
        symbol: Symbol = member,
        materiality: Materiality = Materiality.HIGH,
        probability: String = "0.9",
        ago: Duration = Duration.ofMinutes(2),
        publishedBefore: Duration = Duration.ofSeconds(60),
        late: Boolean = false,
    ): AgentMessage {
        val at = clock.now.minus(ago)
        val published = at.minus(publishedBefore)
        val article = UUID.randomUUID()
        val cluster =
            EventClusterView(
                UUID.randomUUID(),
                Market.KR,
                symbol,
                ClusterKindView.DISCLOSURE,
                article,
                published,
                false,
                null,
                "cluster-v2",
                published,
                1,
            )
        disclosureClusters += cluster
        return DisclosureAssessment
            .message(
                UUID.randomUUID(),
                DisclosureAssessment(Impact.POSITIVE, BigDecimal(probability), DisclosureCategory.CONTRACT, materiality, listOf("공급계약")),
                "ollama:test",
                Market.KR,
                symbol,
                article,
                cluster.id,
                published,
                BigDecimal("0.6"),
                if (late) publishedBefore.minusSeconds(1) else Duration.ofHours(6),
                emptyMap(),
                100,
                at,
            ).also { disclosures += it }
    }

    private fun news(
        symbol: Symbol = member,
        probability: String = "0.85",
        verdict: VerdictView = VerdictView.NEGATIVE,
        withheld: Boolean = false,
        late: Boolean = false,
        backfill: Boolean = false,
        model: String = PRIMARY,
        clusterBackfill: Boolean = false,
        ago: Duration = Duration.ofMinutes(2),
    ): EventClusterView {
        val at = clock.now.minus(ago)
        val article = UUID.randomUUID()
        val c =
            EventClusterView(
                UUID.randomUUID(),
                Market.KR,
                symbol,
                ClusterKindView.NEWS,
                article,
                at.minusSeconds(120),
                clusterBackfill,
                null,
                "cluster-v2",
                at.minusSeconds(60),
                1,
            )
        newsClusters += c
        judgments.getOrPut(article) { mutableListOf() } +=
            JudgmentView(
                UUID.randomUUID(),
                article,
                symbol,
                Market.KR,
                model,
                verdict,
                BigDecimal(probability),
                withheld,
                null,
                at.minusSeconds(120),
                at,
                late,
                backfill,
                "v1",
            )
        return c
    }

    private fun holding(
        symbol: Symbol = held,
        last: String,
        previousClose: String = "100000",
    ) {
        positions +=
            PositionView(
                PaperBookView.TEAM,
                symbol.value,
                Market.KR,
                3,
                BigDecimal("100000"),
                BigDecimal(last),
                null,
                now.minus(Duration.ofDays(3)),
                "team",
                BigDecimal("95000"),
            )

        // 토스 일봉의 timestamp는 그 시장 날짜의 자정(UTC로 온다): 국내는 전날 15:00Z. 오늘 봉은 진행 중이다.
        fun day(
            d: LocalDate,
            close: String,
        ) = CandleView(d.minusDays(1).atTime(15, 0).toInstant(java.time.ZoneOffset.UTC), bd("1"), bd("1"), bd("1"), bd(close), bd("1"))
        bars[symbol] =
            listOf(
                day(sessionDate.minusDays(4), "90000"),
                day(sessionDate.minusDays(3), previousClose),
                day(sessionDate, "1"),
            )
    }

    private fun kospi(
        rate: String,
        asOf: Instant = clock.now,
    ) {
        board.clear()
        board += IndexQuoteView("KOSPI", "코스피", bd("2500"), null, bd(rate), asOf, null, "toss", true)
    }

    private fun bd(s: String) = BigDecimal(s)

    // --- 사건 셋이 각각 회의를 연다 ---

    @Test
    fun aBigDisclosureAssessmentOpensAnEventMeeting() {
        holding(last = "100000")
        val msg = disclosure()
        val run = eventRuns().single()

        assertEquals(Market.KR, run.market)
        val m = meetings.meetings.single()
        assertEquals(MeetingSlot.EVENT, m.slot)
        assertEquals(MeetingBudget.EVENT, m.budget)
        val t = m.triggers.single()
        assertEquals(MeetingTriggerKind.DISCLOSURE, t.kind)
        assertEquals("disclosure:${msg.id}", t.inputRef)
        assertEquals(Duration.ofMinutes(2), m.triggerDelay)
        assertEquals("high", t.values["minMateriality"], "the applied materiality bar")
        assertEquals(BigDecimal("0.6"), t.values["threshold"], "the disclosure assessment's withhold threshold")
        assertEquals(listOf(held, member), m.agendaPool)
    }

    @Test
    fun aStrongPrimaryNewsJudgmentOnANewClusterOpensAnEventMeeting() {
        val c = news()
        eventRuns().single()
        val t =
            meetings.meetings
                .single()
                .triggers
                .single()
        assertEquals(MeetingTriggerKind.NEWS, t.kind)
        assertEquals("cluster:${c.id}", t.inputRef)
        assertEquals(BigDecimal("0.85"), t.values["probability"])
        assertEquals(BigDecimal("0.8"), t.values["threshold"], "the applied news threshold")
    }

    @Test
    fun aTeamHoldingMovingFivePercentFromThePreviousCloseOpensAnEventMeeting() {
        holding(last = "105000")
        eventRuns().single()
        val t =
            meetings.meetings
                .single()
                .triggers
                .single()
        assertEquals(MeetingTriggerKind.PRICE_MOVE, t.kind)
        assertEquals("price:005930@2026-12-07:+1", t.inputRef)
        assertEquals(BigDecimal("100000"), t.values["previousClose"])
        assertEquals(BigDecimal("105000"), t.values["lastPrice"])
        assertEquals(BigDecimal("0.05"), t.values["priceMove"], "the applied price threshold")
        assertEquals(1, t.values["step"])
    }

    @Test
    fun theRepresentativeIndexMovingTwoPercentOpensAMeetingAboutTheHoldingsOnly() {
        holding(last = "100000")
        kospi("-0.021")
        eventRuns().single()
        val m = meetings.meetings.single()
        val t = m.triggers.single()
        assertEquals(MeetingTriggerKind.INDEX_MOVE, t.kind)
        assertEquals("index:KOSPI@2026-12-07:-1", t.inputRef)
        assertEquals(listOf(held), m.agendaPool)
        assertEquals(BigDecimal("0.02"), t.values["indexMove"], "the applied index threshold")
        assertEquals(-1, t.values["step"])
    }

    // --- 열지 않는 것 ---

    @Test
    fun eventsOutsideTheUniverseWithheldLateBackfilledOrBelowTheBarOpenNoMeeting() {
        holding(last = "104900")
        kospi("-0.0199")
        disclosure(symbol = outsider)
        disclosure(materiality = Materiality.MEDIUM)
        disclosure(probability = "0.5")
        disclosure(late = true)
        news(symbol = outsider)
        news(withheld = true)
        news(late = true)
        news(backfill = true)
        news(clusterBackfill = true)
        news(probability = "0.79")
        news(model = "ollama:other")
        news(verdict = VerdictView.NEUTRAL, probability = "0.95")

        assertTrue(eventRuns().isEmpty())
        assertTrue(meetings.meetings.isEmpty())
        assertTrue(meetings.skipped.isEmpty())
        assertEquals(0, llm.calls)
    }

    @Test
    fun aLateDisclosureAssessmentOpensNoMeeting() {
        val msg = disclosure(publishedBefore = Duration.ofMinutes(30), late = true)
        assertTrue(msg.late)
        assertTrue(eventRuns().isEmpty())
        assertTrue(meetings.meetings.isEmpty())
        assertTrue(meetings.skipped.isEmpty())
    }

    /** 공시가 나온 지 1시간이 넘었으면 방금 판정했어도 STALE이다. 늦음 기준(6시간)보다 짧아도 그렇다. */
    @Test
    fun aDisclosureIsStaleFromWhenItWasPublishedNotWhenItWasAssessed() {
        val old = disclosure(ago = Duration.ofMinutes(1), publishedBefore = Duration.ofMinutes(70))
        val fresh = disclosure(symbol = held, ago = Duration.ofMinutes(1), publishedBefore = Duration.ofMinutes(50))
        assertTrue(!old.late)

        eventRuns().single()
        val s = meetings.skipped.single()
        assertEquals(TriggerSkipReason.STALE, s.reason)
        assertEquals("disclosure:${old.id}", s.trigger.inputRef)
        assertEquals(
            "disclosure:${fresh.id}",
            meetings.meetings
                .single()
                .triggers
                .single()
                .inputRef,
        )
    }

    /** 전일 종가는 (종목, 매매일)마다 한 번, 최근 며칠(토스 일봉 count=5)만 받는다. */
    @Test
    fun thePreviousCloseIsFetchedOncePerSymbolAndSessionWithAShortRange() {
        holding(last = "100000")
        repeat(5) {
            assertTrue(eventRuns().isEmpty())
            clock.now = clock.now.plus(Duration.ofMinutes(1))
        }
        assertEquals(listOf(held to 5), candleCalls)

        clock.now = Instant.parse("2026-12-08T01:00:00Z")
        eventRuns()
        assertEquals(listOf(held to 5, held to 5), candleCalls, "a new session asks again")
    }

    @Test
    fun afterAFailedPreviousCloseTheSymbolIsNotAskedForTenMinutes() {
        holding(last = "106000")
        candlesFail = true
        assertTrue(eventRuns().isEmpty())
        assertEquals(1, candleCalls.size)

        candlesFail = false
        clock.now = clock.now.plus(Duration.ofMinutes(9))
        assertTrue(eventRuns().isEmpty())
        assertEquals(1, candleCalls.size)

        clock.now = clock.now.plus(Duration.ofMinutes(1))
        eventRuns().single()
        assertEquals(2, candleCalls.size)
        assertEquals(
            MeetingTriggerKind.PRICE_MOVE,
            meetings.meetings
                .single()
                .triggers
                .single()
                .kind,
        )
    }

    @Test
    fun noPreviousCloseAlsoWaitsTenMinutes() {
        holding(last = "106000")
        bars[held] = emptyList()
        assertTrue(eventRuns().isEmpty())
        clock.now = clock.now.plus(Duration.ofMinutes(5))
        assertTrue(eventRuns().isEmpty())
        assertEquals(1, candleCalls.size)
    }

    @Test
    fun anIndexValueFromAnotherDayOpensNoMeeting() {
        holding(last = "100000")
        kospi("-0.025", asOf = now.minus(Duration.ofDays(1)))
        assertTrue(eventRuns().isEmpty())
        assertEquals(0, llm.calls)
    }

    @Test
    fun outsideTheRegularSessionAnEventIsRecordedOnceWithItsReasonAndOpensNoMeeting() {
        clock.now = Instant.parse("2026-12-07T07:00:00Z")
        val c = news()
        assertTrue(eventRuns().isEmpty())
        assertTrue(eventRuns().isEmpty())

        assertTrue(meetings.meetings.isEmpty())
        val s = meetings.skipped.single()
        assertEquals(TriggerSkipReason.OUTSIDE_SESSION, s.reason)
        assertEquals("cluster:${c.id}", s.trigger.inputRef)
    }

    @Test
    fun priceAndIndexMovesAreNotLookedAtOutsideTheSession() {
        clock.now = Instant.parse("2026-12-07T07:00:00Z")
        holding(last = "110000")
        kospi("-0.03")
        assertTrue(eventRuns().isEmpty())
        assertTrue(meetings.skipped.isEmpty())
    }

    // --- 상한 ---

    @Test
    fun theSameInputOpensOnlyOneMeeting() {
        news()
        eventRuns().single()
        clock.now = clock.now.plus(Duration.ofHours(3))
        assertTrue(eventRuns().isEmpty())
        assertEquals(1, meetings.meetings.size)
    }

    private fun wideService(symbols: List<Symbol>): TeamMeetingUseCase {
        val wide =
            object : IndexConstituentQuery by mockk() {
                override fun tradableMembers() = symbols.map { IndexMemberView("KOSPI200", Market.KR, it, it.value) }
            }
        val settings = TeamMeetingSettings(enabled = true)
        val tools = TeamMeetingTools(market, clusters, judgmentQuery, mockk(), trading, messages)
        val chair = MeetingChair(llm, tools, meetings, clock, MeetingBudget(), MeetingBudget.EVENT) { _, _ -> true }
        val service =
            TeamMeetingUseCase(
                chair,
                meetings,
                llm,
                trading,
                wide,
                clusters,
                MeetingTriggerScanner(messages, clusters, judgmentQuery, market, settings.eventLimits, settings.eventLookback),
                MarketCalendar.WEEKDAYS,
                settings,
                clock,
            )
        return service
    }

    @Test
    fun atMostSixEventMeetingsADayAndTheRestAreRecordedAsDailyCap() {
        val symbols = (1..7).map { Symbol("00000$it") }
        positions.clear()
        symbols.forEach { holding(it, last = "100000") }
        val service = wideService(symbols)
        clock.now = Instant.parse("2026-12-07T00:05:00Z")
        for (s in symbols) {
            news(symbol = s, ago = Duration.ofSeconds(30))
            service.runDue()
            clock.now = clock.now.plus(Duration.ofMinutes(25))
        }
        assertEquals(6, meetings.meetings.count { it.slot == MeetingSlot.EVENT })
        val capped = meetings.skipped.single()
        assertEquals(TriggerSkipReason.DAILY_CAP, capped.reason)
        assertEquals(symbols.last(), capped.trigger.symbol)
    }

    /** ADR-0041: 그 밖의 사건은 하루 4번까지 회의를 열고 5번째는 OTHER_CAP이다. 그 뒤에도 보유 종목 사건은 남은 2번을 쓴다. */
    @Test
    fun otherEventsOpenFourMeetingsADayAndHoldingsEventsUseTheRest() {
        val others = (1..5).map { Symbol("00000$it") }
        val owned = listOf(Symbol("000011"), Symbol("000012"))
        positions.clear()
        owned.forEach { holding(it, last = "100000") }
        val service = wideService(others + owned)
        clock.now = Instant.parse("2026-12-07T00:05:00Z")
        for (s in others + owned) {
            news(symbol = s, ago = Duration.ofSeconds(30))
            service.runDue()
            clock.now = clock.now.plus(Duration.ofMinutes(25))
        }
        val events = meetings.meetings.filter { it.slot == MeetingSlot.EVENT }
        assertEquals(6, events.size)
        assertEquals(others.take(4) + owned, events.map { it.triggers.single().symbol })
        val capped = meetings.skipped.single()
        assertEquals(TriggerSkipReason.OTHER_CAP, capped.reason)
        assertEquals(others.last(), capped.trigger.symbol)
    }

    @Test
    fun eventsWithinTwentyMinutesOfTheLastMeetingWaitAndAreGatheredIntoTheNextOne() {
        news(symbol = member)
        eventRuns().single()
        val firstEnd = meetings.ends.single().endedAt

        clock.now = firstEnd.plus(Duration.ofMinutes(5))
        holding(last = "106000")
        val laterNews = news(symbol = held, ago = Duration.ofMinutes(1))
        assertTrue(eventRuns().isEmpty())
        clock.now = firstEnd.plus(Duration.ofMinutes(15))
        assertTrue(eventRuns().isEmpty())
        assertTrue(meetings.skipped.isEmpty())

        clock.now = firstEnd.plus(Duration.ofMinutes(20))
        eventRuns().single()
        val second = meetings.meetings.last()
        assertEquals(
            setOf("price:005930@2026-12-07:+1", "cluster:${laterNews.id}"),
            second.triggers.map { it.inputRef }.toSet(),
        )
        // 가격 사건은 처음 본 때(끝나고 5분)부터 잰다.
        val price = second.triggers.single { it.kind == MeetingTriggerKind.PRICE_MOVE }
        assertEquals(firstEnd.plus(Duration.ofMinutes(5)), price.observedAt)
        assertEquals(Duration.ofMinutes(16), second.triggerDelay)
    }

    @Test
    fun theSameSymbolOpensAMeetingOnlyOnceInTwoHours() {
        news(symbol = member)
        eventRuns().single()
        val firstStart = meetings.meetings.single().startedAt

        clock.now = firstStart.plus(Duration.ofMinutes(40))
        val again = news(symbol = member, ago = Duration.ofMinutes(1))
        assertTrue(eventRuns().isEmpty())
        val s = meetings.skipped.single()
        assertEquals(TriggerSkipReason.SUBJECT_COOLDOWN, s.reason)
        assertEquals("cluster:${again.id}", s.trigger.inputRef)

        clock.now = firstStart.plus(Duration.ofHours(2))
        news(symbol = member, ago = Duration.ofMinutes(1))
        eventRuns().single()
        assertEquals(2, meetings.meetings.size)
    }

    @Test
    fun onlyOneMeetingRunsAtATimeAcrossMarkets() {
        news()
        var nested: List<TeamMeetingRun>? = null
        llm.during = { if (nested == null) nested = service.runDue() }
        eventRuns().single()
        assertEquals(emptyList(), nested)
        assertEquals(1, meetings.meetings.size)
    }

    @Test
    fun theScheduledMeetingIsOnlyBeforeTheOpen() {
        clock.now = Instant.parse("2026-12-06T23:25:00Z")
        val runs = service.runDue()
        assertEquals(listOf(MeetingSlot.PRE_OPEN), runs.map { it.slot })
        assertNull(meetings.meetings.single().firstTrigger)
        // 옛 장중 회의 시각(11:30)에는 사건이 없으면 회의가 없다.
        clock.now = Instant.parse("2026-12-07T02:30:00Z")
        assertTrue(service.runDue().isEmpty())
    }

    @Test
    fun noEventMeetingWhenEventsAreTurnedOff() {
        news()
        assertTrue(useCase(TeamMeetingSettings(enabled = true, eventsEnabled = false)).runDue().isEmpty())
    }

    private companion object {
        const val PRIMARY = "jev"
    }
}
