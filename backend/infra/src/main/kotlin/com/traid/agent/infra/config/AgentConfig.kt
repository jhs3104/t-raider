package com.traid.agent.infra.config

import com.traid.account.query.AccountQuery
import com.traid.agent.command.application.AgentLlm
import com.traid.agent.command.application.AgentSettings
import com.traid.agent.command.application.AgentStatusBoard
import com.traid.agent.command.application.AssessDisclosuresUseCase
import com.traid.agent.command.application.AssessMarketMoodUseCase
import com.traid.agent.command.application.DeliberationFollowUps
import com.traid.agent.command.application.DeliberationUseCase
import com.traid.agent.command.application.MarketCalendar
import com.traid.agent.command.application.MeetingChair
import com.traid.agent.command.application.MeetingTriggerScanner
import com.traid.agent.command.application.OpinionSnapshotBuilder
import com.traid.agent.command.application.TeamMeetingSettings
import com.traid.agent.command.application.TeamMeetingTools
import com.traid.agent.command.application.TeamMeetingUseCase
import com.traid.agent.command.application.TradeOpinionUseCase
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.vo.EventMeetingLimits
import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.OpinionTriggerConfig
import com.traid.agent.infra.client.OllamaAgentLlm
import com.traid.agent.infra.persistence.JdbcAgentMessageStore
import com.traid.agent.infra.persistence.JdbcAgentRejectionStore
import com.traid.agent.infra.persistence.JdbcTeamMeetingStore
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentSaved
import com.traid.market.query.IndexConstituentQuery
import com.traid.market.query.IndicatorHistoryQuery
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleQuery
import com.traid.news.query.EventClusterQuery
import com.traid.support.config.TraidProperties
import com.traid.support.ollama.LocalLlmGate
import com.traid.trading.query.TradingQuery
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** agent는 주문 포트를 갖지 않는다. LLM이 주문을 정하지 않는다(ADR-0021). */
@Configuration
class AgentConfig {
    @Bean
    fun agentLlm(
        props: TraidProperties,
        gate: LocalLlmGate,
    ): AgentLlm = OllamaAgentLlm(props.ollama.baseUrl, props.ollama.model, gate)

    @Bean
    fun agentSettings(props: TraidProperties): AgentSettings {
        val a = props.agent
        return AgentSettings(
            disclosureThreshold = a.disclosure.threshold,
            moodThreshold = a.mood.threshold,
            krMoodAt = a.mood.krAt,
            usBeforeOpen = a.mood.usBeforeOpen,
            llmDeadlineBeforeOpen = a.mood.llmDeadlineBeforeOpen,
            opinionThreshold = a.opinion.threshold,
            trigger =
                OpinionTriggerConfig(
                    maxPerCycle = a.opinion.maxPerCycle,
                    maxQueue = a.opinion.maxQueue,
                    maxAttempts = a.opinion.maxAttempts,
                    symbolCooldown = a.opinion.symbolCooldown,
                    lateAfter = a.opinion.lateAfter,
                ),
            disclosureMaxAttempts = a.opinion.maxAttempts,
            deliberationEnabled = a.deliberation.enabled,
            deliberationMaxPerCycle = a.deliberation.maxPerCycle,
        )
    }

    @Bean
    fun agentStatusBoard() = AgentStatusBoard()

    @Bean
    fun agentMessageStore(
        jdbc: JdbcTemplate,
        transactions: PlatformTransactionManager,
        llm: AgentLlm,
        board: AgentStatusBoard,
    ) = JdbcAgentMessageStore(jdbc, transactions, llm, board)

    @Bean
    fun agentRejectionStore(jdbc: JdbcTemplate): AgentRejectionRepository = JdbcAgentRejectionStore(jdbc)

    @Bean
    fun agentMarketCalendar(
        market: MarketQuery,
        clock: Clock,
    ): MarketCalendar = IndexBoardCalendar(market, clock)

    @Bean
    fun opinionSnapshotBuilder(
        llm: AgentLlm,
        clusters: EventClusterQuery,
        judgments: JudgmentQuery,
        market: MarketQuery,
        listed: ListedStockQuery,
        account: AccountQuery,
        store: JdbcAgentMessageStore,
        calendar: MarketCalendar,
    ) = OpinionSnapshotBuilder(
        clusters,
        judgments,
        market,
        { runCatching { account.instrumentNames() }.getOrDefault(emptyMap()) + listed.names() },
        store,
        calendar,
    ) { llm.modelId }

    @Bean
    fun tradeOpinionService(
        llm: AgentLlm,
        clusters: EventClusterQuery,
        judgments: JudgmentQuery,
        snapshots: OpinionSnapshotBuilder,
        account: AccountQuery,
        trading: TradingQuery,
        index: IndexConstituentQuery,
        store: JdbcAgentMessageStore,
        rejections: AgentRejectionRepository,
        settings: AgentSettings,
        clock: Clock,
        board: AgentStatusBoard,
    ) = TradeOpinionUseCase(llm, clusters, judgments, snapshots, account, trading, index, store, rejections, settings, clock, board)

    /** 그림자 협의(ADR-0022 1단계). 엔진은 이 결과를 쓰지 않는다. */
    @Bean
    fun deliberationService(
        llm: AgentLlm,
        snapshots: OpinionSnapshotBuilder,
        market: MarketQuery,
        clusters: EventClusterQuery,
        index: IndexConstituentQuery,
        account: AccountQuery,
        trading: TradingQuery,
        store: JdbcAgentMessageStore,
        rejections: AgentRejectionRepository,
        disclosures: AssessDisclosuresUseCase,
        settings: AgentSettings,
        clock: Clock,
        board: AgentStatusBoard,
    ) = DeliberationUseCase(
        llm,
        snapshots,
        DeliberationFollowUps(market, clusters, index, store, disclosures) { llm.modelId },
        clusters,
        account,
        trading,
        store,
        rejections,
        settings,
        clock,
        board,
    )

    @Bean
    fun teamMeetingStore(
        jdbc: JdbcTemplate,
        transactions: PlatformTransactionManager,
    ) = JdbcTeamMeetingStore(jdbc, transactions)

    /** ADR-0037의 팀 회의와 ADR-0038의 사건 회의. 회의 도구와 사건 찾기는 다른 컨텍스트의 query만 읽는다. */
    @Bean
    fun teamMeetingService(
        props: TraidProperties,
        llm: AgentLlm,
        market: MarketQuery,
        clusters: EventClusterQuery,
        judgments: JudgmentQuery,
        articles: ArticleQuery,
        trading: TradingQuery,
        index: IndexConstituentQuery,
        store: JdbcAgentMessageStore,
        meetings: JdbcTeamMeetingStore,
        calendar: MarketCalendar,
        clock: Clock,
    ): TeamMeetingUseCase {
        val t = props.agent.team
        val e = t.event
        val chair =
            MeetingChair(
                llm,
                TeamMeetingTools(market, clusters, judgments, articles, trading, store),
                meetings,
                clock,
                MeetingBudget(t.maxRounds, t.maxDuration, t.maxToolRequests),
                MeetingBudget(e.maxRounds, e.maxDuration, e.maxToolRequests),
                calendar::isTradingDay,
            )
        val settings =
            TeamMeetingSettings(
                enabled = t.enabled,
                poolSize = t.poolSize,
                eventsEnabled = e.enabled,
                eventLimits =
                    EventMeetingLimits(
                        maxPerDay = e.maxPerDay,
                        minGap = e.minGap,
                        subjectCooldown = e.symbolCooldown,
                        maxAge = e.maxAge,
                        newsMinProbability = e.newsMinProbability,
                        priceMove = e.priceMove,
                        indexMove = e.indexMove,
                    ),
                eventLookback = e.lookback,
            )
        val triggers = MeetingTriggerScanner(store, clusters, judgments, market, settings.eventLimits, settings.eventLookback)
        return TeamMeetingUseCase(
            chair,
            meetings,
            llm,
            trading,
            index,
            clusters,
            triggers,
            calendar,
            settings,
            clock,
        )
    }

    @Bean
    fun opinionWaker(service: TradeOpinionUseCase) = OpinionWaker(service)

    @Bean
    fun assessDisclosuresService(
        llm: AgentLlm,
        clusters: EventClusterQuery,
        articles: ArticleQuery,
        listed: ListedStockQuery,
        store: JdbcAgentMessageStore,
        rejections: AgentRejectionRepository,
        settings: AgentSettings,
        clock: Clock,
        waker: OpinionWaker,
    ) = AssessDisclosuresUseCase(llm, clusters, articles, { listed.names() }, store, rejections, settings, clock) { waker.wake() }

    @Bean
    fun marketMoodService(
        llm: AgentLlm,
        indicators: IndicatorHistoryQuery,
        clusters: EventClusterQuery,
        articles: ArticleQuery,
        store: JdbcAgentMessageStore,
        rejections: AgentRejectionRepository,
        calendar: MarketCalendar,
        settings: AgentSettings,
        clock: Clock,
    ) = AssessMarketMoodUseCase(llm, indicators, clusters, articles, store, rejections, calendar, settings, clock)
}

class IndexBoardCalendar(
    private val market: MarketQuery,
    private val clock: Clock,
) : MarketCalendar {
    override fun isTradingDay(
        market: Market,
        date: LocalDate,
    ): Boolean {
        if (!MarketCalendar.WEEKDAYS.isTradingDay(market, date)) return false
        if (date != MarketSessions.tradingDateOf(market, clock.instant())) return true
        val ids = if (market == Market.KR) setOf("KOSPI") else setOf("NASDAQ_COMPOSITE", "SP500")
        val status = runCatching { this.market.indexBoard() }.getOrDefault(emptyList()).firstOrNull { it.id in ids }?.status
        return status != SessionStatus.HOLIDAY
    }
}

class OpinionWaker(
    private val service: TradeOpinionUseCase,
) {
    private val log = LoggerFactory.getLogger(OpinionWaker::class.java)
    private val pending = AtomicBoolean(false)
    private val executor =
        Executors.newSingleThreadExecutor { r -> Thread(r, "traid-opinion-wake").apply { isDaemon = true } }

    fun wake() {
        if (!pending.compareAndSet(false, true)) return
        executor.execute {
            pending.set(false)
            try {
                service.scan()
            } catch (e: Exception) {
                log.warn("opinion scan after an event failed: {}", e.javaClass.simpleName)
            }
        }
    }
}

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class JudgmentSavedListener(
    private val waker: OpinionWaker,
    private val judgments: JudgmentQuery,
) {
    @EventListener
    fun on(event: JudgmentSaved) {
        if (event.symbol != null && event.modelId == judgments.primaryModelId()) waker.wake()
    }
}

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class AgentScheduler(
    private val mood: AssessMarketMoodUseCase,
    private val disclosures: AssessDisclosuresUseCase,
    private val opinions: TradeOpinionUseCase,
    private val deliberations: DeliberationUseCase,
    private val teamMeetings: TeamMeetingUseCase,
    private val rejections: AgentRejectionRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(AgentScheduler::class.java)

    @Scheduled(initialDelayString = "PT45S", fixedDelayString = "PT1M")
    fun moods() {
        try {
            mood
                .runDue()
                .filter {
                    it.outcome.startsWith(
                        "saved",
                    ) ||
                        it.outcome.startsWith("llm_retry") ||
                        it.outcome.startsWith("failed")
                }.forEach {
                    log.info("Market mood {} {}: {}", it.market, it.sessionDate, it.outcome)
                }
        } catch (e: Exception) {
            log.error("Market mood run failed", e)
        }
    }

    @Scheduled(initialDelayString = "PT50S", fixedDelayString = "\${traid.agent.opinion.scan-interval:PT1M}")
    fun disclosuresAndOpinions() {
        try {
            val r = disclosures.assessPending()
            if (r.saved + r.rejected > 0) log.info("Disclosure assessments: {}", r)
        } catch (e: Exception) {
            log.error("Disclosure assessment run failed", e)
        }
        try {
            val r = opinions.scan()
            if (r.saved + r.rejected > 0) log.info("Trade opinions: saved={} rejected={} plan={}", r.saved, r.rejected, r.plan)
        } catch (e: Exception) {
            log.error("Trade opinion scan failed", e)
        }
    }

    @Scheduled(initialDelayString = "PT80S", fixedDelayString = "\${traid.agent.opinion.scan-interval:PT1M}")
    fun shadowDeliberations() {
        try {
            val r = deliberations.scan()
            if (r.started > 0) log.info("Deliberations (shadow): {}", r)
        } catch (e: Exception) {
            log.error("Deliberation scan failed", e)
        }
    }

    /** traid.agent.team.enabled가 꺼져 있으면 아무것도 하지 않는다. */
    @Scheduled(initialDelayString = "PT90S", fixedDelayString = "PT1M")
    fun teamMeetings() {
        try {
            teamMeetings.runDue()
        } catch (e: Exception) {
            log.error("Team meeting run failed", e)
        }
    }

    @Scheduled(initialDelayString = "PT10M", fixedDelayString = "P1D")
    fun purgeRejections() {
        try {
            rejections.purgeOlderThan(clock.instant().minus(REJECTION_RETENTION))
        } catch (e: Exception) {
            log.warn("agent rejection purge failed: {}", e.javaClass.simpleName)
        }
    }

    private companion object {
        val REJECTION_RETENTION: Duration = Duration.ofDays(90)
    }
}
