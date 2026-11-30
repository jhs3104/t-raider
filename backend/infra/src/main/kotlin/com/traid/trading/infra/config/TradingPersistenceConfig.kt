package com.traid.trading.infra.config

import com.traid.trading.command.application.BacktestResultStore
import com.traid.trading.command.application.KillSwitchService
import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.application.PaperBrokerStore
import com.traid.trading.command.application.TransactionRunner
import com.traid.trading.command.domain.repository.ClosedTradeRepository
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PendingFxRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.infra.file.LoadedRules
import com.traid.trading.infra.file.TradingRulesLoader
import com.traid.trading.infra.persistence.JdbcBacktestResultStore
import com.traid.trading.infra.persistence.JdbcClosedTradeRepository
import com.traid.trading.infra.persistence.JdbcDailyLedgerRepository
import com.traid.trading.infra.persistence.JdbcEngineStatusStore
import com.traid.trading.infra.persistence.JdbcKillSwitchStore
import com.traid.trading.infra.persistence.JdbcOrderRepository
import com.traid.trading.infra.persistence.JdbcPaperBrokerStore
import com.traid.trading.infra.persistence.JdbcPendingFxRepository
import com.traid.trading.infra.persistence.JdbcPositionRepository
import com.traid.trading.infra.persistence.RulesFingerprint
import com.traid.trading.infra.persistence.SpringTransactionRunner
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock

/**
 * 규칙 파일을 한 번 읽어 둔 것. 읽기에 실패해도 객체는 만들어진다: app은 규칙이 깨져도 떠야 하고(조회 API는 503),
 * engine은 [require]에서 실패해서 시작하지 않는다(fail closed).
 */
class TradingRulesHolder(
    externalPath: String?,
) {
    private val result: Result<LoadedRules> = runCatching { TradingRulesLoader.load(externalPath) }

    fun require(): LoadedRules = result.getOrThrow()

    fun loadedOrNull(): LoadedRules? = result.getOrNull()

    fun problem(): String? = result.exceptionOrNull()?.message

    /** 주문에 남기는 규칙 버전과 해시. 규칙을 읽지 못한 프로세스는 주문을 내지 않으므로 자리 표시만 둔다. */
    fun fingerprint(): RulesFingerprint =
        loadedOrNull()?.let { RulesFingerprint(it.version, it.hash) } ?: RulesFingerprint("unloaded", "unloaded")
}

/** trading 컨텍스트의 저장소와 규칙 파일. app(조회·비상 정지·백테스트)과 engine이 함께 쓴다. */
@Configuration
class TradingPersistenceConfig {
    @Bean
    fun tradingRules(
        @Value("\${TRADING_RULES_FILE:}") path: String,
    ) = TradingRulesHolder(path)

    @Bean
    fun tradingOrders(
        jdbc: JdbcTemplate,
        rules: TradingRulesHolder,
    ): OrderRepository = JdbcOrderRepository(jdbc) { rules.fingerprint() }

    @Bean
    fun tradingPositions(jdbc: JdbcTemplate): PositionRepository = JdbcPositionRepository(jdbc)

    @Bean
    fun tradingLedgers(jdbc: JdbcTemplate): DailyLedgerRepository = JdbcDailyLedgerRepository(jdbc)

    @Bean
    fun tradingPendingFx(jdbc: JdbcTemplate): PendingFxRepository = JdbcPendingFxRepository(jdbc)

    @Bean
    fun tradingClosedTrades(jdbc: JdbcTemplate): ClosedTradeRepository = JdbcClosedTradeRepository(jdbc)

    @Bean
    fun tradingEngineStatus(jdbc: JdbcTemplate): JdbcEngineStatusStore = JdbcEngineStatusStore(jdbc)

    @Bean
    fun tradingKillSwitchStore(jdbc: JdbcTemplate): KillSwitchStore = JdbcKillSwitchStore(jdbc)

    @Bean
    fun tradingKillSwitchService(
        store: KillSwitchStore,
        clock: Clock,
    ) = KillSwitchService(store, clock)

    @Bean
    fun tradingBacktests(jdbc: JdbcTemplate): BacktestResultStore = JdbcBacktestResultStore(jdbc)

    @Bean
    fun tradingPaperBrokerStore(jdbc: JdbcTemplate): PaperBrokerStore = JdbcPaperBrokerStore(jdbc)

    @Bean
    fun tradingTransactions(txManager: PlatformTransactionManager): TransactionRunner = SpringTransactionRunner(txManager)
}
