package com.traid.engine

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.support.toss.TossClient
import com.traid.trading.command.application.Broker
import com.traid.trading.command.application.EngineInputsProbe
import com.traid.trading.command.application.EngineStartup
import com.traid.trading.command.application.EngineStatusStore
import com.traid.trading.command.application.FillProcessor
import com.traid.trading.command.application.FxSettler
import com.traid.trading.command.application.HaltMarker
import com.traid.trading.command.application.InputTimes
import com.traid.trading.command.application.KillSwitch
import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.application.OrderGateway
import com.traid.trading.command.application.OrderIdGenerator
import com.traid.trading.command.application.PaperBroker
import com.traid.trading.command.application.PaperBrokerStore
import com.traid.trading.command.application.PortfolioAssembler
import com.traid.trading.command.application.QuoteSource
import com.traid.trading.command.application.ReconcileOnStartup
import com.traid.trading.command.application.RunTradingCycle
import com.traid.trading.command.application.TradingCalendar
import com.traid.trading.command.application.TransactionRunner
import com.traid.trading.command.domain.repository.ClosedTradeRepository
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PendingFxRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.TradingMode
import com.traid.trading.command.domain.vo.TradingScope
import com.traid.trading.infra.adapter.CompositeKillSwitch
import com.traid.trading.infra.adapter.PendingKillState
import com.traid.trading.infra.adapter.StopFile
import com.traid.trading.infra.client.TossIndexCloses
import com.traid.trading.infra.client.TossQuoteSource
import com.traid.trading.infra.client.TossTradingCalendar
import com.traid.trading.infra.config.TradingRulesHolder
import com.traid.trading.infra.file.LoadedRules
import com.traid.trading.infra.persistence.JdbcEngineStatusStore
import com.traid.trading.infra.persistence.JdbcNewsGateBlockStore
import com.traid.trading.infra.persistence.RulesFingerprint
import com.traid.trading.infra.persistence.ViewIndexMembershipSource
import com.traid.trading.infra.persistence.ViewIndicatorSource
import com.traid.trading.infra.persistence.ViewJudgmentSource
import com.traid.trading.infra.persistence.ViewMoodSource
import com.traid.trading.infra.persistence.ViewOpinionSource
import com.traid.trading.infra.persistence.ViewTeamDecisionSource
import com.traid.trading.infra.persistence.ViewWatchlistSource
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

class CandidateTracker {
    @Volatile private var current: List<Symbol> = emptyList()

    fun set(candidates: List<Instrument>) {
        current = candidates.map { it.symbol }
    }

    fun symbols(): List<Symbol> = current
}

/** paper 말고는 받지 않는다. 다른 값이면 엔진은 시작하지 않는다(fail closed). */
object TradingModeGuard {
    fun require(raw: String?): TradingMode {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value.equals("paper", ignoreCase = true)) return TradingMode.PAPER
        throw IllegalStateException(
            "Engine refuses to start: trading mode '$value' is not supported. Only 'paper' is allowed (ADR-0016, 0018).",
        )
    }
}

/** 실제 주문 금지: 주문은 OrderGateway를 거쳐 PaperBroker로만 간다. */
@Configuration
class EngineConfig {
    @Bean
    fun tradingMode(
        @Value("\${traid.trading.mode:paper}") raw: String,
    ): TradingMode = TradingModeGuard.require(raw)

    /** 규칙 파일이 없거나 잘못됐으면 엔진은 시작하지 않는다(fail closed). */
    @Bean
    fun loadedRules(holder: TradingRulesHolder): LoadedRules =
        try {
            holder.require()
        } catch (e: Exception) {
            throw IllegalStateException("Engine refuses to start: ${e.message}", e)
        }

    @Bean
    fun stopFile(
        @Value("\${traid.trading.stop-file:}") path: String,
    ) = StopFile(StopFile.resolve(path))

    /** DB에 쓰지 못한 시작 시 전체 정지를 메모리에 들고 다시 쓴다. 그동안 비상 정지는 이 값을 따른다. */
    @Bean
    fun pendingKillState() = PendingKillState()

    @Bean
    fun killSwitch(
        store: KillSwitchStore,
        stopFile: StopFile,
        clock: Clock,
        pending: PendingKillState,
    ): KillSwitch = CompositeKillSwitch(store, stopFile, clock, pending)

    @Bean
    fun judgmentSource(
        jdbc: JdbcTemplate,
        rules: LoadedRules,
    ) = ViewJudgmentSource(jdbc, rules.rules.primaryModel)

    @Bean
    fun watchlistSource(jdbc: JdbcTemplate) = ViewWatchlistSource(jdbc)

    /** ADR-0021: 매매 의견과 시장 분위기는 계약 뷰 trading_opinion_v, trading_mood_v로만 읽는다. */
    @Bean
    fun opinionSource(jdbc: JdbcTemplate) = ViewOpinionSource(jdbc)

    @Bean
    fun moodSource(jdbc: JdbcTemplate) = ViewMoodSource(jdbc)

    /** ADR-0037: 팀 결정은 계약 뷰 trading_team_decision_v로만 읽는다. */
    @Bean
    fun teamDecisionSource(jdbc: JdbcTemplate) = ViewTeamDecisionSource(jdbc)

    /** ADR-0018 보강 5: 지수 구성 종목은 계약 뷰 trading_index_member_v로만 읽는다. */
    @Bean
    fun indexMembershipSource(jdbc: JdbcTemplate) = ViewIndexMembershipSource(jdbc)

    @Bean
    fun candidateTracker() = CandidateTracker()

    @Bean
    fun tossQuotes(
        toss: ObjectProvider<TossClient>,
        clock: Clock,
        watchlist: ViewWatchlistSource,
        positions: PositionRepository,
        jdbc: JdbcTemplate,
        tracker: CandidateTracker,
        rules: LoadedRules,
    ) = TossQuoteSource(
        toss.ifAvailable,
        clock,
        trackedSymbols = {
            val listed = if (rules.rules.scope == TradingScope.WATCHLIST) watchlist.watchlist().map { it.symbol } else emptyList()
            (listed + tracker.symbols() + positions.findAll().map { it.symbol }).distinct()
        },
        fallbackFx = { ViewIndicatorSource(jdbc).usdKrw() },
    )

    /** 시장 추세 관문(ADR-0035 2단계)의 지수 종가. 측정과 같은 지수(KOSPI 지표, SPY)를 토스 GET으로 읽는다. */
    @Bean
    fun indexCloses(
        toss: ObjectProvider<TossClient>,
        clock: Clock,
    ) = TossIndexCloses(toss.ifAvailable, clock)

    /** 뉴스 관문(ADR-0035 3단계)에 막힌 후보. 이 표는 engine만 쓴다. */
    @Bean
    fun newsGateBlocks(
        jdbc: JdbcTemplate,
        rules: LoadedRules,
    ) = JdbcNewsGateBlockStore(jdbc) { RulesFingerprint(rules.version, rules.hash) }

    @Bean
    fun tradingCalendar(
        toss: ObjectProvider<TossClient>,
        clock: Clock,
    ): TradingCalendar = TossTradingCalendar(toss.ifAvailable, clock)

    @Bean
    fun broker(
        quotes: QuoteSource,
        rules: LoadedRules,
        clock: Clock,
        store: PaperBrokerStore,
        calendar: TradingCalendar,
        tx: TransactionRunner,
    ): Broker =
        PaperBroker(quotes, rules.rules.costs, clock, store, tx) { market: Market, at ->
            MarketSessions.status(market, at) { calendar.isTradingDay(market, it) } == SessionStatus.OPEN
        }

    @Bean
    fun portfolioAssembler(
        positions: PositionRepository,
        orders: OrderRepository,
    ) = PortfolioAssembler(positions, orders)

    @Bean
    fun orderIds() = OrderIdGenerator { OrderId("eng-" + UUID.randomUUID()) }

    @Bean
    fun orderGateway(
        broker: Broker,
        killSwitch: KillSwitch,
        orders: OrderRepository,
        ledgers: DailyLedgerRepository,
        pendingFx: PendingFxRepository,
        portfolios: PortfolioAssembler,
        rules: LoadedRules,
        quotes: QuoteSource,
        ids: OrderIdGenerator,
        clock: Clock,
        mode: TradingMode,
        tx: TransactionRunner,
        @Value("\${traid.trading.max-quote-age:PT60S}") maxQuoteAge: Duration,
        @Value("\${traid.trading.max-fx-age:PT60S}") maxFxAge: Duration,
    ) = OrderGateway(
        broker,
        killSwitch,
        orders,
        ledgers,
        pendingFx,
        portfolios,
        rules.limits,
        quotes,
        ids,
        clock,
        mode,
        tx,
        maxQuoteAge,
        maxFxAge,
    )

    @Bean
    fun fillProcessor(
        broker: Broker,
        orders: OrderRepository,
        positions: PositionRepository,
        ledgers: DailyLedgerRepository,
        trades: ClosedTradeRepository,
        quotes: QuoteSource,
        clock: Clock,
        pendingFx: PendingFxRepository,
        tx: TransactionRunner,
    ) = FillProcessor(broker, orders, positions, ledgers, trades, quotes, clock, pendingFx, tx)

    @Bean
    fun fxSettler(
        pendingFx: PendingFxRepository,
        quotes: QuoteSource,
        ledgers: DailyLedgerRepository,
        trades: ClosedTradeRepository,
        clock: Clock,
        tx: TransactionRunner,
        @Value("\${traid.trading.max-fx-age:PT60S}") maxFxAge: Duration,
    ) = FxSettler(pendingFx, quotes, ledgers, trades, clock, tx, maxFxAge)

    @Bean
    fun haltMarker(stopFile: StopFile) = HaltMarker { stopFile.create() }

    @Bean
    fun engineInputs(
        quotes: TossQuoteSource,
        judgments: ViewJudgmentSource,
    ) = object : EngineInputsProbe {
        override fun tossConfigured() = quotes.enabled

        override fun inputTimes(now: Instant) =
            InputTimes(
                quotes.lastPriceFetchAt,
                runCatching { judgments.latestJudgedAt(now) }.getOrNull(),
                runCatching { judgments.latestNasdaqAt(now) }.getOrNull(),
            )
    }

    @Bean
    fun reconcileOnStartup(
        broker: Broker,
        orders: OrderRepository,
        positions: PositionRepository,
    ) = ReconcileOnStartup(broker, orders, positions)

    @Bean
    fun engineStartup(
        reconcile: ReconcileOnStartup,
        killSwitchStore: KillSwitchStore,
        killSwitch: KillSwitch,
        haltMarker: HaltMarker,
        pending: PendingKillState,
        status: JdbcEngineStatusStore,
        judgments: ViewJudgmentSource,
        rules: LoadedRules,
        inputs: EngineInputsProbe,
        mode: TradingMode,
        clock: Clock,
    ) = EngineStartup(
        reconcile,
        killSwitchStore,
        killSwitch,
        haltMarker,
        pending,
        status,
        status,
        judgments,
        rules.rules,
        rules.version,
        rules.hash,
        inputs,
        mode,
        clock,
    )

    @Bean
    fun runTradingCycle(
        rules: LoadedRules,
        broker: Broker,
        gateway: OrderGateway,
        fills: FillProcessor,
        killSwitch: KillSwitch,
        quotes: QuoteSource,
        judgments: ViewJudgmentSource,
        watchlist: ViewWatchlistSource,
        calendar: TradingCalendar,
        orders: OrderRepository,
        positions: PositionRepository,
        portfolios: PortfolioAssembler,
        status: EngineStatusStore,
        clock: Clock,
        startup: EngineStartup,
        fxSettler: FxSettler,
        membership: ViewIndexMembershipSource,
        tracker: CandidateTracker,
        opinions: ViewOpinionSource,
        moods: ViewMoodSource,
        indexCloses: TossIndexCloses,
        newsGateBlocks: JdbcNewsGateBlockStore,
        teamDecisions: ViewTeamDecisionSource,
    ) = RunTradingCycle(
        rules.rules,
        broker,
        gateway,
        fills,
        killSwitch,
        quotes,
        judgments,
        watchlist,
        calendar,
        orders,
        positions,
        portfolios,
        status,
        clock,
        entryGate = startup,
        standingAlerts = { startup.alerts() + rules.alerts },
        fxSettler = fxSettler,
        membership = membership,
        onCandidates = tracker::set,
        limits = rules.limits,
        opinionSource = opinions,
        moodSource = moods,
        indexCloses = indexCloses,
        recentJudgments = judgments,
        newsGateBlocks = newsGateBlocks,
        teamDecisions = teamDecisions,
    )

    @Bean
    fun engineRunner(
        cycle: RunTradingCycle,
        startup: EngineStartup,
        rules: LoadedRules,
        mode: TradingMode,
        @Value("\${traid.trading.cycle-delay:PT10S}") delay: Duration,
        @Value("\${traid.trading.autostart:true}") autostart: Boolean,
    ) = EngineRunner(cycle, startup, rules, mode, delay, autostart)
}
