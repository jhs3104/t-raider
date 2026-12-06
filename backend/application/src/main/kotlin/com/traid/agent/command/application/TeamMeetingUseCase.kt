package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.MeetingTrigger
import com.traid.agent.command.domain.entity.SkippedMeetingTrigger
import com.traid.agent.command.domain.repository.TeamMeetingRepository
import com.traid.agent.command.domain.service.EventMeetingService
import com.traid.agent.command.domain.service.TeamMeetingScheduleService
import com.traid.agent.command.domain.vo.EventMeetingLimits
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.market.query.IndexConstituentQuery
import com.traid.news.query.EventClusterQuery
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.TradingQuery
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class TeamMeetingSettings(
    /** 코드 기본값은 false다. 출고 설정은 켠다(ADR-0037 변경 2026-12-06, 켜기). */
    val enabled: Boolean = false,
    /** 종목 역할이 브리핑에서 볼 후보 수(보유 종목 제외). 의제에 오르는 후보는 많아야 5개다. */
    val poolSize: Int = 10,
    val candidateLookback: Duration = Duration.ofHours(24),
    /** 사건 회의(ADR-0038). 팀 회의가 켜져 있을 때만 돈다. */
    val eventsEnabled: Boolean = true,
    val eventLimits: EventMeetingLimits = EventMeetingLimits(),
    /** 공시 판정과 사건 묶음을 거슬러 찾는 기간. [EventMeetingLimits.maxAge]보다 길어야 오래된 사건이 기록 없이 빠지지 않는다. */
    val eventLookback: Duration = Duration.ofHours(2),
) {
    init {
        require(poolSize in 1..30) { "team meeting pool size" }
        require(eventLookback > eventLimits.maxAge) { "event lookback" }
    }
}

data class TeamMeetingRun(
    val market: Market,
    val slot: MeetingSlot,
    val outcome: MeetingOutcome?,
    val failure: String?,
)

/**
 * 팀 회의를 연다. 정해진 회의는 시장마다 하루 한 번(정규장 시작 40분 전)이고, 장중에는 사건이 회의를 연다(ADR-0038).
 * 같은 시장·매매일의 정해진 회의는 한 번만 연다. 회의는 시장을 합쳐 한 번에 하나만 돈다.
 * 정해진 회의의 후보 범위는 엔진과 같은 대상 종목(지수 구성 종목) 가운데 최근 사건 묶음이 열린 종목과 TEAM 장부의 보유 종목이다.
 */
class TeamMeetingUseCase(
    private val chair: MeetingChair,
    private val meetings: TeamMeetingRepository,
    private val llm: AgentLlm,
    private val trading: TradingQuery,
    private val index: IndexConstituentQuery,
    private val clusters: EventClusterQuery,
    private val triggers: MeetingTriggerScanner,
    private val calendar: MarketCalendar,
    private val settings: TeamMeetingSettings,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(TeamMeetingUseCase::class.java)
    private val running = AtomicBoolean(false)

    /** 기다리는 사건을 처음 본 시각. 가격·지수 사건은 볼 때마다 새로 만들어져서, 사건에서 회의까지의 시간을 처음 본 때부터 재려고 둔다. */
    private val firstSeen = ConcurrentHashMap<String, Instant>()

    fun runDue(): List<TeamMeetingRun> {
        if (!settings.enabled || !llm.enabled) return emptyList()
        if (!running.compareAndSet(false, true)) return emptyList()
        try {
            val scheduled = Market.entries.mapNotNull { runScheduled(it) }
            val events = if (settings.eventsEnabled) Market.entries.mapNotNull { runEvent(it) } else emptyList()
            return scheduled + events
        } finally {
            running.set(false)
        }
    }

    private fun holdings(market: Market) =
        trading
            .positions(PaperBookView.TEAM)
            .filter { it.market == market }

    private fun members(market: Market): Set<Symbol> =
        index
            .tradableMembers()
            .filter { it.market == market }
            .map { it.symbol }
            .toSet()

    private fun runScheduled(market: Market): TeamMeetingRun? {
        val now = clock.instant()
        val due = TeamMeetingScheduleService.due(market, now) { calendar.isTradingDay(market, it) } ?: return null
        return try {
            if (meetings.held(market, due.sessionDate, due.slot)) return null
            val holdings = holdings(market).mapNotNull { runCatching { Symbol(it.symbol) }.getOrNull() }
            val members = members(market)
            val candidates =
                clusters
                    .openedSince(now.minus(settings.candidateLookback), null, false)
                    .filter { it.market == market && it.symbol != null && it.symbol in members && it.symbol !in holdings }
                    .sortedByDescending { it.firstPublishedAt }
                    .mapNotNull { it.symbol }
                    .distinct()
                    .take(settings.poolSize)
            val outcome = chair.hold(market, due.sessionDate, due.slot, holdings, candidates)
            log.info("Team meeting {} {} {}: {}", market, due.sessionDate, due.slot, outcome)
            TeamMeetingRun(market, due.slot, outcome, null)
        } catch (e: Exception) {
            log.warn("team meeting {} {} failed: {}", market, due.slot, e.javaClass.simpleName)
            TeamMeetingRun(market, due.slot, null, e.javaClass.simpleName)
        }
    }

    /** 사건 회의(ADR-0038). 상한이나 장 밖 때문에 열지 않은 사건은 이유와 함께 기록하고, 간격 때문에 기다리는 사건은 다음 판단에 다시 든다. */
    private fun runEvent(market: Market): TeamMeetingRun? {
        val now = clock.instant()
        return try {
            val sessionDate = MarketSessions.tradingDateOf(market, now)
            val inSession = TeamMeetingScheduleService.inRegularSession(market, now) { calendar.isTradingDay(market, it) }
            val positions = holdings(market)
            val holdings = positions.mapNotNull { runCatching { Symbol(it.symbol) }.getOrNull() }
            val found = triggers.scan(market, sessionDate, now, inSession, members(market) + holdings, positions)
            forgetOld(now)
            if (found.isEmpty()) return null
            val recorded = meetings.recordedTriggerRefs(market, found.map { it.inputRef })
            val fresh = found.filter { it.inputRef !in recorded }.distinctBy { it.inputRef }.map(::firstSeenAt)
            if (fresh.isEmpty()) return null

            val limits = settings.eventLimits
            val history = meetings.eventHistory(market, sessionDate, now.minus(maxOf(limits.subjectCooldown, limits.minGap)))
            val plan = EventMeetingService.plan(fresh, history, holdings.toSet(), now, inSession, limits)
            if (plan.skipped.isNotEmpty()) {
                meetings.insertSkippedTriggers(plan.skipped.map { (t, reason) -> SkippedMeetingTrigger(t, reason, now) })
                plan.skipped.forEach { firstSeen.remove(it.first.inputRef) }
                log.info("Team event triggers not held {}: {}", market, plan.skipped.groupingBy { it.second }.eachCount())
            }
            if (plan.open.isEmpty()) return null
            val outcome = chair.holdEvent(market, sessionDate, holdings, plan.open)
            plan.open.forEach { firstSeen.remove(it.inputRef) }
            log.info("Team event meeting {} {} ({} triggers): {}", market, sessionDate, plan.open.size, outcome)
            TeamMeetingRun(market, MeetingSlot.EVENT, outcome, null)
        } catch (e: Exception) {
            log.warn("team event meeting {} failed: {}", market, e.javaClass.simpleName)
            TeamMeetingRun(market, MeetingSlot.EVENT, null, e.javaClass.simpleName)
        }
    }

    private fun firstSeenAt(t: MeetingTrigger): MeetingTrigger {
        val first = firstSeen.merge(t.inputRef, t.observedAt) { a, b -> minOf(a, b) }!!
        if (first == t.observedAt) return t
        // 사건 시각을 따로 갖지 않는 사건(가격·지수 등)은 오래됨도 처음 본 때부터 잰다.
        return t.copy(observedAt = first, occurredAt = if (t.occurredAt == t.observedAt) first else t.occurredAt)
    }

    private fun forgetOld(now: Instant) {
        val before = now.minus(settings.eventLookback)
        firstSeen.entries.removeIf { it.value.isBefore(before) }
    }
}
