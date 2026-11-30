package com.traid.agent.infra.config

import com.traid.account.query.AccountQuery
import com.traid.agent.command.application.AgentLlm
import com.traid.agent.command.application.AgentSettings
import com.traid.agent.command.application.AgentStatusBoard
import com.traid.agent.command.application.AssessDisclosuresService
import com.traid.agent.command.application.AssessMarketMoodService
import com.traid.agent.command.application.DeliberationFollowUps
import com.traid.agent.command.application.DeliberationService
import com.traid.agent.command.application.MarketCalendar
import com.traid.agent.command.application.OpinionSnapshotBuilder
import com.traid.agent.command.application.TradeOpinionService
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.vo.OpinionTriggerConfig
import com.traid.agent.infra.client.OllamaAgentLlm
import com.traid.agent.infra.persistence.JdbcAgentMessageStore
import com.traid.agent.infra.persistence.JdbcAgentRejectionStore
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

/**
 * agent 컨텍스트의 배선 (ADR-0021). 로컬 LLM은 `OLLAMA_BASE_URL`·`OLLAMA_MODEL`이 비면 꺼지고 앱은 그대로 뜬다(새 환경변수는 없다).
 * agent는 다른 컨텍스트를 query 패키지로만 읽고, 주문 포트를 갖지 않는다.
 */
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

    /** 휴장일: 주말과, 오늘이면 지수판이 말하는 휴장(토스 장 상태). 미래 날짜는 주말만 안다. */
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
    ) = TradeOpinionService(llm, clusters, judgments, snapshots, account, trading, index, store, rejections, settings, clock, board)

    /** 협의 1단계(그림자, ADR-0022). 엔진은 이 결과를 쓰지 않는다(규칙 파일이 opinion-v2를 고정한다). */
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
        disclosures: AssessDisclosuresService,
        settings: AgentSettings,
        clock: Clock,
        board: AgentStatusBoard,
    ) = DeliberationService(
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
    fun opinionWaker(service: TradeOpinionService) = OpinionWaker(service)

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
    ) = AssessDisclosuresService(llm, clusters, articles, { listed.names() }, store, rejections, settings, clock) { waker.wake() }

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
    ) = AssessMarketMoodService(llm, indicators, clusters, articles, store, rejections, calendar, settings, clock)
}

/** 휴장일 판단. 거래일 규칙은 `MarketSessions`와 같고, 오늘의 휴장은 지수판의 장 상태(토스)로 안다. */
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

/**
 * 판정·공시 판정이 저장되면 의견 작업자를 깨운다(같은 프로세스 안, ADR-0021 8절). 깨우는 일은 따로 도는 스레드 하나에서 하고,
 * 이미 깨운 일이 기다리고 있으면 더 쌓지 않는다. 기준은 1분마다 도는 훑기이고 이것은 빨리 시작하게 할 뿐이다.
 */
class OpinionWaker(
    private val service: TradeOpinionService,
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

/** 판정 저장 알림을 받는다. `judgment.query`의 형만 쓰고 `judgment.command`는 모른다. 주 판정자의 종목 판정일 때만 깨운다. */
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

/**
 * 에이전트 스케줄러. 분위기는 1분마다 "만들 때가 됐나"를 보고, 공시 판정과 의견 훑기는 `traid.agent.opinion.scan-interval`(기본 1분)마다 돈다.
 * 버린 출력은 90일이 지나면 하루 한 번 지운다.
 */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class AgentScheduler(
    private val mood: AssessMarketMoodService,
    private val disclosures: AssessDisclosuresService,
    private val opinions: TradeOpinionService,
    private val deliberations: DeliberationService,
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

    /**
     * 그림자 협의(ADR-0022 1단계). 한 번짜리 의견 훑기와 다른 스케줄이라 협의가 길어져도(한 순환 최대 3건 x LLM 3~4번)
     * 다음 한 번짜리 의견 훑기를 미루지 않는다. 실패해도 한 번짜리 의견과 엔진에는 영향이 없다.
     */
    @Scheduled(initialDelayString = "PT80S", fixedDelayString = "\${traid.agent.opinion.scan-interval:PT1M}")
    fun shadowDeliberations() {
        try {
            val r = deliberations.scan()
            if (r.started > 0) log.info("Deliberations (shadow): {}", r)
        } catch (e: Exception) {
            log.error("Deliberation scan failed", e)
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
