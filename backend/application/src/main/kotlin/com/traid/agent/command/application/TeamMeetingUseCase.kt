package com.traid.agent.command.application

import com.traid.agent.command.domain.repository.TeamMeetingRepository
import com.traid.agent.command.domain.service.TeamMeetingScheduleService
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.query.IndexConstituentQuery
import com.traid.news.query.EventClusterQuery
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.TradingQuery
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

data class TeamMeetingSettings(
    /** 출고 설정은 false다. 켜면 2단계(그림자)로 회의만 연다(ADR-0037 11절). */
    val enabled: Boolean = false,
    /** 종목 역할이 브리핑에서 볼 후보 수(보유 종목 제외). 의제에 오르는 후보는 많아야 5개다. */
    val poolSize: Int = 10,
    val candidateLookback: Duration = Duration.ofHours(24),
) {
    init {
        require(poolSize in 1..30) { "team meeting pool size" }
    }
}

data class TeamMeetingRun(
    val market: Market,
    val outcome: MeetingOutcome?,
    val failure: String?,
)

/**
 * 시장마다 하루 세 번 회의를 연다(ADR-0037 3절). 같은 시장·매매일·회의 때는 한 번만 연다.
 * 후보 범위는 엔진과 같은 대상 종목(지수 구성 종목) 가운데 최근 사건 묶음이 열린 종목과 TEAM 장부의 보유 종목이다.
 */
class TeamMeetingUseCase(
    private val chair: MeetingChair,
    private val meetings: TeamMeetingRepository,
    private val llm: AgentLlm,
    private val trading: TradingQuery,
    private val index: IndexConstituentQuery,
    private val clusters: EventClusterQuery,
    private val calendar: MarketCalendar,
    private val settings: TeamMeetingSettings,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(TeamMeetingUseCase::class.java)
    private val running = AtomicBoolean(false)

    fun runDue(): List<TeamMeetingRun> {
        if (!settings.enabled || !llm.enabled) return emptyList()
        if (!running.compareAndSet(false, true)) return emptyList()
        try {
            return Market.entries.mapNotNull { runFor(it) }
        } finally {
            running.set(false)
        }
    }

    private fun runFor(market: Market): TeamMeetingRun? {
        val now = clock.instant()
        val due = TeamMeetingScheduleService.due(market, now) { calendar.isTradingDay(market, it) } ?: return null
        return try {
            if (meetings.held(market, due.sessionDate, due.slot)) return null
            val holdings =
                trading
                    .positions(PaperBookView.TEAM)
                    .filter { it.market == market }
                    .mapNotNull { runCatching { Symbol(it.symbol) }.getOrNull() }
            val members =
                index
                    .tradableMembers()
                    .filter { it.market == market }
                    .map { it.symbol }
                    .toSet()
            val candidates =
                clusters
                    .openedSince(now.minus(settings.candidateLookback), null, false)
                    .filter { it.market == market && it.symbol != null && it.symbol in members && it.symbol !in holdings }
                    .sortedByDescending { it.firstPublishedAt }
                    .mapNotNull { it.symbol }
                    .distinct()
                    .take(settings.poolSize)
            val outcome = chair.hold(market, due.sessionDate, due.slot, holdings, candidates)
            log.info("Team meeting (shadow) {} {} {}: {}", market, due.sessionDate, due.slot, outcome)
            TeamMeetingRun(market, outcome, null)
        } catch (e: Exception) {
            log.warn("team meeting {} {} failed: {}", market, due.slot, e.javaClass.simpleName)
            TeamMeetingRun(market, null, e.javaClass.simpleName)
        }
    }
}
