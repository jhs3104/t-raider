package com.traid.trading.infra.config

import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.ModelCheckGateQuery
import com.traid.support.config.TraidProperties
import com.traid.support.dart.DartListClient
import com.traid.support.toss.TossClient
import com.traid.trading.command.application.BacktestExecutor
import com.traid.trading.command.application.BacktestResultStore
import com.traid.trading.command.application.BacktestRunner
import com.traid.trading.command.application.BacktestUseCase
import com.traid.trading.command.application.ClassifiedDisclosureStore
import com.traid.trading.command.application.CountDisclosureSignalsUseCase
import com.traid.trading.command.application.DisabledDisclosureHistory
import com.traid.trading.command.application.DisclosureCountRunner
import com.traid.trading.command.application.DisclosureCountStore
import com.traid.trading.command.application.DisclosureHistorySource
import com.traid.trading.command.application.DisclosureScoreStore
import com.traid.trading.command.application.DisclosureScoringRunner
import com.traid.trading.command.application.EngineStatusStore
import com.traid.trading.command.application.KillSwitch
import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.application.PortfolioAssembler
import com.traid.trading.command.application.RollingBacktestRunner
import com.traid.trading.command.application.RollingBacktestStore
import com.traid.trading.command.application.RollingBacktestUseCase
import com.traid.trading.command.application.ScoreChartSignalsUseCase
import com.traid.trading.command.application.ScoreDisclosureSignalsUseCase
import com.traid.trading.command.application.SignalScoreStore
import com.traid.trading.command.application.SignalScoringRunner
import com.traid.trading.command.domain.repository.ClosedTradeRepository
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PendingFxRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.vo.CostAssumptions
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.infra.adapter.CompositeKillSwitch
import com.traid.trading.infra.adapter.RequestPacer
import com.traid.trading.infra.adapter.StopFile
import com.traid.trading.infra.client.DartDisclosureHistory
import com.traid.trading.infra.client.TossBacktestBars
import com.traid.trading.infra.client.TossIndexBars
import com.traid.trading.infra.client.TossQuoteSource
import com.traid.trading.infra.persistence.JdbcClassifiedDisclosureStore
import com.traid.trading.infra.persistence.JdbcDisclosureCountStore
import com.traid.trading.infra.persistence.JdbcDisclosureScoreStore
import com.traid.trading.infra.persistence.JdbcRollingBacktestStore
import com.traid.trading.infra.persistence.JdbcSignalScoreStore
import com.traid.trading.infra.persistence.ViewIndexMembershipSource
import com.traid.trading.infra.persistence.ViewJudgmentSource
import com.traid.trading.infra.persistence.ViewWatchlistSource
import com.traid.trading.infra.query.GoLiveGateQueryAdapter
import com.traid.trading.infra.query.MeasurementQueryService
import com.traid.trading.infra.query.TradingQueryService
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.MeasurementQuery
import com.traid.trading.query.TradingQuery
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock

/** 백테스트 실행마다 규칙 파일을 다시 확인한다. 읽지 못하면 실행할 때 실패한다. */
fun interface BacktestRunnerFactory {
    fun create(): BacktestRunner
}

private val MAX_MEASUREMENT_TIMEOUT: java.time.Duration = java.time.Duration.ofHours(2)

private val MAX_DISCLOSURE_TIMEOUT: java.time.Duration = java.time.Duration.ofHours(6)

/** 엔진(engine 모듈)은 이 설정을 올리지 않는다. 규칙 파일이 깨져도 app은 뜨고, 백테스트는 503으로 거절한다. */
@Configuration
class TradingAppConfig {
    @Bean
    fun tradingStopFile(
        @Value("\${traid.trading.stop-file:}") path: String,
    ) = StopFile(StopFile.resolve(path))

    @Bean
    fun tradingKillSwitch(
        store: KillSwitchStore,
        stopFile: StopFile,
        clock: Clock,
    ): KillSwitch = CompositeKillSwitch(store, stopFile, clock)

    @Bean
    fun tradingAppQuotes(
        toss: ObjectProvider<TossClient>,
        clock: Clock,
        positions: PositionRepository,
        jdbc: JdbcTemplate,
    ) = TossQuoteSource(
        toss.ifAvailable,
        clock,
        trackedSymbols = { positions.findAll().map { it.symbol } },
        fallbackFx = {
            com.traid.trading.infra.persistence
                .ViewIndicatorSource(jdbc)
                .usdKrw()
        },
    )

    @Bean
    fun tradingPortfolios(
        positions: PositionRepository,
        orders: OrderRepository,
    ) = PortfolioAssembler(positions, orders)

    @Bean
    fun tradingQuery(
        positions: PositionRepository,
        orders: OrderRepository,
        ledgers: DailyLedgerRepository,
        rules: TradingRulesHolder,
        quotes: TossQuoteSource,
        killSwitch: KillSwitch,
        killStore: KillSwitchStore,
        pendingFx: PendingFxRepository,
        status: EngineStatusStore,
        backtests: BacktestResultStore,
        trades: ClosedTradeRepository,
        portfolios: PortfolioAssembler,
        clock: Clock,
    ): TradingQuery =
        TradingQueryService(
            positions,
            orders,
            ledgers,
            rules.loadedOrNull()?.limits ?: TradingLimits(),
            quotes,
            killSwitch,
            killStore,
            pendingFx,
            status,
            backtests,
            trades,
            portfolios,
            clock,
        )

    /** 일반 백테스트와 두 측정(ADR-0033)이 같이 쓴다. 한 번에 하나만 돈다. */
    @Bean
    fun tradingBacktestExecutor() = BacktestExecutor()

    @Bean
    fun tradingBacktestRunners(
        rules: TradingRulesHolder,
        jdbc: JdbcTemplate,
        toss: ObjectProvider<TossClient>,
        quotes: TossQuoteSource,
        backtests: BacktestResultStore,
        clock: Clock,
        @Value("\${traid.backtest.candles-per-second:4}") candlesPerSecond: Double,
    ): BacktestRunnerFactory {
        val pacer = RequestPacer.perSecond(candlesPerSecond)
        return BacktestRunnerFactory {
            val loaded = rules.require()
            BacktestRunner(
                loaded.rules,
                loaded.limits,
                ViewWatchlistSource(jdbc),
                TossBacktestBars(toss.ifAvailable, pacer, clock),
                ViewJudgmentSource(jdbc, loaded.rules.primaryModel),
                backtests,
                { quotes.usdKrw() },
                clock,
                ViewIndexMembershipSource(jdbc),
                TossIndexBars(toss.ifAvailable, pacer, clock),
            )
        }
    }

    @Bean
    fun tradingBacktestService(
        runners: BacktestRunnerFactory,
        executor: BacktestExecutor,
        @Value("\${traid.backtest.timeout:PT5M}") timeout: java.time.Duration,
    ): BacktestUseCase =
        BacktestUseCase(
            { runners.create() },
            timeout.coerceIn(java.time.Duration.ofSeconds(30), BacktestUseCase.DEFAULT_TIMEOUT),
            executor,
        )

    @Bean
    fun tradingSignalScores(jdbc: JdbcTemplate): SignalScoreStore = JdbcSignalScoreStore(jdbc)

    @Bean
    fun tradingRollingBacktests(jdbc: JdbcTemplate): RollingBacktestStore = JdbcRollingBacktestStore(jdbc)

    @Bean
    fun tradingClassifiedDisclosures(jdbc: JdbcTemplate): ClassifiedDisclosureStore = JdbcClassifiedDisclosureStore(jdbc)

    @Bean
    fun tradingDisclosureCounts(jdbc: JdbcTemplate): DisclosureCountStore = JdbcDisclosureCountStore(jdbc)

    @Bean
    fun tradingDisclosureScores(jdbc: JdbcTemplate): DisclosureScoreStore = JdbcDisclosureScoreStore(jdbc)

    /** DART 키가 없으면 꺼진 채로 만들어지고, 실행할 때 409로 거절한다. 앱은 뜬다. */
    @Bean
    @Profile("!fake")
    fun tradingDisclosureHistory(
        props: TraidProperties,
        @Value("\${traid.backtest.dart-requests-per-second:4}") dartPerSecond: Double,
        @Value("\${traid.backtest.dart-max-calls-per-run:15000}") maxCalls: Int,
    ): DisclosureHistorySource =
        DartDisclosureHistory(DartListClient(props.dart), DartDisclosureHistory.pacer(dartPerSecond), maxCalls.coerceAtLeast(1))

    /** fake 프로필은 키가 있어도 DART를 부르지 않는다. */
    @Bean
    @Profile("fake")
    fun fakeDisclosureHistory(): DisclosureHistorySource = DisabledDisclosureHistory

    @Bean
    fun tradingMeasurementQuery(
        scores: SignalScoreStore,
        rolling: RollingBacktestStore,
        disclosureCounts: DisclosureCountStore,
        disclosureScores: DisclosureScoreStore,
    ): MeasurementQuery = MeasurementQueryService(scores, rolling, disclosureCounts, disclosureScores)

    @Bean
    fun tradingCountDisclosureSignals(
        runners: BacktestRunnerFactory,
        source: DisclosureHistorySource,
        disclosures: ClassifiedDisclosureStore,
        counts: DisclosureCountStore,
        executor: BacktestExecutor,
        clock: Clock,
        @Value("\${traid.backtest.disclosure-timeout:PT3H}") timeout: java.time.Duration,
    ): CountDisclosureSignalsUseCase =
        CountDisclosureSignalsUseCase(
            { DisclosureCountRunner(runners.create(), source, disclosures, counts, clock) },
            timeout.coerceIn(java.time.Duration.ofSeconds(30), MAX_DISCLOSURE_TIMEOUT),
            executor,
        )

    /** 저장한 공시만 읽으므로 DART 키가 없어도, fake 프로필에서도 돈다. 일봉은 토스에서 받는다. */
    @Bean
    fun tradingScoreDisclosureSignals(
        runners: BacktestRunnerFactory,
        disclosures: ClassifiedDisclosureStore,
        scores: DisclosureScoreStore,
        executor: BacktestExecutor,
        clock: Clock,
        @Value("\${traid.backtest.measurement-timeout:PT30M}") timeout: java.time.Duration,
    ): ScoreDisclosureSignalsUseCase =
        ScoreDisclosureSignalsUseCase(
            { DisclosureScoringRunner(runners.create(), disclosures, scores, clock) },
            timeout.coerceIn(java.time.Duration.ofSeconds(30), MAX_MEASUREMENT_TIMEOUT),
            executor,
        )

    @Bean
    fun tradingScoreChartSignals(
        runners: BacktestRunnerFactory,
        scores: SignalScoreStore,
        executor: BacktestExecutor,
        clock: Clock,
        @Value("\${traid.backtest.measurement-timeout:PT30M}") timeout: java.time.Duration,
    ): ScoreChartSignalsUseCase =
        ScoreChartSignalsUseCase(
            { SignalScoringRunner(runners.create(), scores, clock) },
            timeout.coerceIn(java.time.Duration.ofSeconds(30), MAX_MEASUREMENT_TIMEOUT),
            executor,
        )

    @Bean
    fun tradingRollingBacktestService(
        runners: BacktestRunnerFactory,
        rolling: RollingBacktestStore,
        executor: BacktestExecutor,
        clock: Clock,
        @Value("\${traid.backtest.measurement-timeout:PT30M}") timeout: java.time.Duration,
    ): RollingBacktestUseCase =
        RollingBacktestUseCase(
            { RollingBacktestRunner(runners.create(), rolling, clock) },
            timeout.coerceIn(java.time.Duration.ofSeconds(30), MAX_MEASUREMENT_TIMEOUT),
            executor,
        )

    /** 규칙 파일을 읽지 못하면 ADR-0016 기본값. */
    @Bean
    fun comparisonCosts(rules: TradingRulesHolder): com.traid.evaluation.query.ComparisonCosts =
        com.traid.evaluation.query.ComparisonCosts {
            val c = rules.loadedOrNull()?.rules?.costs ?: CostAssumptions()
            c.roundTripKrPct to c.roundTripUsPct
        }

    @Bean
    fun tradingGoLiveGate(
        modelCheck: ModelCheckGateQuery,
        samples: GoLiveSampleQuery,
        query: TradingQuery,
        rules: TradingRulesHolder,
        props: TraidProperties,
        clock: Clock,
    ): GoLiveGateQuery {
        val costs = { rules.loadedOrNull()?.rules?.costs ?: CostAssumptions() }
        return GoLiveGateQueryAdapter(
            modelCheck,
            samples,
            query,
            { rules.loadedOrNull()?.rules?.primaryModel ?: props.judgment.primaryModel },
            { costs().roundTripKrPct },
            { costs().roundTripUsPct },
            clock,
            // 규칙 파일을 읽지 못하면 모든 진입 경로를 켠 것으로 본다(fail closed: 기준이 늘기만 한다).
            entryPaths = {
                rules.loadedOrNull()?.rules?.let {
                    com.traid.trading.command.domain.vo.EntryPaths
                        .of(it)
                } ?: com.traid.trading.command.domain.vo.EntryPaths.ALL
            },
            opinionModel = {
                val r = rules.loadedOrNull()?.rules
                if (r == null) {
                    // 무엇을 셀지 모르면 0건으로 센다(fail closed: 통과하지 못한다).
                    "unknown" to "unknown"
                } else {
                    r.opinion.model.ifBlank { "none" } to r.opinion.promptVersion
                }
            },
        )
    }
}
