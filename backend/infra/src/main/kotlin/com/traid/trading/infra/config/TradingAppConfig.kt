package com.traid.trading.infra.config

import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.ModelCheckGateQuery
import com.traid.support.config.TraidProperties
import com.traid.support.toss.TossClient
import com.traid.trading.command.application.BacktestResultStore
import com.traid.trading.command.application.BacktestRunner
import com.traid.trading.command.application.BacktestUseCase
import com.traid.trading.command.application.EngineStatusStore
import com.traid.trading.command.application.KillSwitch
import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.application.PortfolioAssembler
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
import com.traid.trading.infra.client.TossBacktestBars
import com.traid.trading.infra.client.TossQuoteSource
import com.traid.trading.infra.persistence.ViewIndexMembershipSource
import com.traid.trading.infra.persistence.ViewJudgmentSource
import com.traid.trading.infra.persistence.ViewWatchlistSource
import com.traid.trading.infra.query.GoLiveGateQueryAdapter
import com.traid.trading.infra.query.TradingQueryService
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.TradingQuery
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock

/**
 * app 쪽의 trading 배선: 조회, 비상 정지 쓰기, 백테스트, 통과 기준. 엔진(engine 모듈)은 이 설정을 올리지 않는다.
 * 규칙 파일이 깨져 있어도 app은 뜬다. 조회는 기본 한도로 보여 주고, 백테스트는 503으로 거절한다.
 */
@Configuration
class TradingAppConfig {
    @Bean
    fun tradingStopFile(
        @Value("\${traid.trading.stop-file:}") path: String,
    ) = StopFile(StopFile.resolve(path))

    /** app이 읽는 비상 정지 상태. 엔진과 같은 두 경로(DB, 정지 파일)를 같은 규칙으로 읽는다. */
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

    @Bean
    fun tradingBacktestService(
        rules: TradingRulesHolder,
        jdbc: JdbcTemplate,
        toss: ObjectProvider<TossClient>,
        quotes: TossQuoteSource,
        backtests: BacktestResultStore,
        props: TraidProperties,
        clock: Clock,
        @Value("\${traid.backtest.candles-per-second:4}") candlesPerSecond: Double,
        @Value("\${traid.backtest.timeout:PT5M}") timeout: java.time.Duration,
    ): BacktestUseCase {
        // 시작할 때 값을 검사한다(범위 밖이면 앱이 뜨지 않는다). 속도 조절기는 실행마다 새로 만들지 않고 하나를 공유해 실행 사이에도 속도를 지킨다.
        val pacer = RequestPacer.perSecond(candlesPerSecond)
        return BacktestUseCase({
            val loaded = rules.require()
            BacktestRunner(
                loaded.rules,
                loaded.limits,
                ViewWatchlistSource(jdbc),
                TossBacktestBars(toss.ifAvailable, pacer),
                ViewJudgmentSource(jdbc, loaded.rules.primaryModel),
                backtests,
                { quotes.usdKrw() },
                clock,
                ViewIndexMembershipSource(jdbc),
            )
        }, timeout.coerceIn(java.time.Duration.ofSeconds(30), BacktestUseCase.DEFAULT_TIMEOUT))
    }

    /** 에이전트 비교 표(evaluation)의 비용 가정은 규칙 파일의 값이다. 읽지 못하면 ADR-0016 기본값. */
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
            // 규칙 파일을 읽지 못하면 두 뉴스 경로를 모두 켠 것으로 본다(fail closed: 기준이 늘기만 한다).
            newsPaths = {
                rules.loadedOrNull()?.rules?.let {
                    com.traid.trading.command.domain.vo
                        .NewsPaths(it.entry.enabled, it.opinion.enabled)
                } ?: com.traid.trading.command.domain.vo.NewsPaths.BOTH
            },
            opinionModel = {
                val r = rules.loadedOrNull()?.rules
                if (r == null) {
                    // 무엇을 셀지 모르면 0건으로 센다(통과하지 못한다).
                    "unknown" to "unknown"
                } else {
                    r.opinion.model.ifBlank { "none" } to r.opinion.promptVersion
                }
            },
        )
    }
}
