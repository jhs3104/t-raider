package com.traid.trading.query

import com.traid.trading.command.application.BacktestResultStore
import com.traid.trading.command.application.EngineStatusStore
import com.traid.trading.command.application.KillSwitch
import com.traid.trading.command.application.QuoteSource
import com.traid.trading.command.application.RuleStat
import com.traid.trading.command.domain.DailyLedger
import com.traid.trading.command.domain.DailyLedgerRepository
import com.traid.trading.command.domain.LimitsState
import com.traid.trading.command.domain.Order
import com.traid.trading.command.domain.OrderKind
import com.traid.trading.command.domain.OrderRepository
import com.traid.trading.command.domain.OrderStatus
import com.traid.trading.command.domain.PositionRepository
import com.traid.trading.command.domain.TradingLimits
import com.traid.trading.command.domain.TradingMode
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Clock
import java.time.Instant

class TradingQueryService(
    private val positions: PositionRepository,
    private val orders: OrderRepository,
    private val ledgers: DailyLedgerRepository,
    private val limits: TradingLimits,
    private val quotes: QuoteSource,
    private val killSwitch: KillSwitch,
    private val status: EngineStatusStore,
    private val backtests: BacktestResultStore,
    private val clock: Clock,
) : TradingQuery {
    override fun positions(): List<PositionView> {
        val protective =
            orders
                .findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN))
                .filter { it.kind == OrderKind.PROTECTIVE_STOP }
                .associateBy { it.symbol }
        return positions.findAll().sortedBy { it.symbol.value }.map { p ->
            val last = quotes.lastPrice(p.symbol, p.market)?.price
            PositionView(
                symbol = p.symbol.value,
                market = p.market,
                quantity = p.quantity,
                avgCost = p.avgCost,
                lastPrice = last,
                returnPct =
                    last
                        ?.subtract(p.avgCost)
                        ?.multiply(BigDecimal(100))
                        ?.divide(p.avgCost, MathContext.DECIMAL64)
                        ?.setScale(2, RoundingMode.HALF_UP),
                openedAt = p.openedAt,
                entryRuleId = p.entryRuleId,
                protectiveStopPrice = protective[p.symbol]?.limitPrice,
            )
        }
    }

    override fun orders(limit: Int): List<OrderView> =
        orders
            .findCreatedSince(Instant.EPOCH)
            .sortedWith(compareByDescending<Order> { it.createdAt }.thenByDescending { it.id.value })
            .take(limit)
            .map(::toView)

    override fun limitsToday(): LimitsUsageView {
        val ledger = ledgers.get(DailyLedger.dateOf(clock.instant()))
        val held = positions.findAll().size
        val halted = ledger.realizedPnlKrw <= limits.dailyLossKrw.negate() || ledger.ordersSubmitted >= limits.maxOrdersPerDay
        return LimitsUsageView(
            ledger.date,
            ledger.ordersSubmitted,
            limits.maxOrdersPerDay,
            ledger.realizedPnlKrw,
            limits.dailyLossKrw,
            held,
            limits.maxHoldings,
            limits.perSymbolMaxKrw,
            halted,
        )
    }

    override fun engineStatus(): EngineStatusView {
        val ks = runCatching { killSwitch.state() }.getOrNull()
        val saved = status.find()
        return EngineStatusView(
            mode = TradingMode.PAPER.name,
            killSwitchStopped = ks?.stopped ?: true,
            killSwitchReason = ks?.reason ?: if (ks == null) "kill switch unreadable" else null,
            lastCycleAt = saved?.lastCycleAt,
            lastCycleSummary = saved?.lastCycleSummary,
        )
    }

    override fun latestBacktest(): BacktestSummaryView? =
        backtests.latest()?.let { r ->
            BacktestSummaryView(
                r.ranAt,
                r.ruleSetVersion,
                r.from,
                r.to,
                r.result.tradeCount,
                r.result.netPnlKrw,
                r.result.maxDrawdownKrw,
                r.result.winRate,
                r.result.byEntryRule.map(::stat),
                r.result.byExitRule.map(::stat),
                r.result.optimistic,
            )
        }

    private fun stat(s: RuleStat) = RuleStatView(s.ruleId, s.trades, s.wins, s.netPnlKrw)

    private fun toView(o: Order) =
        OrderView(
            id = o.id.value,
            mode = o.mode.name,
            status = o.status.name,
            kind = o.kind.name,
            ruleId = o.ruleId,
            symbol = o.symbol.value,
            market = o.market,
            side = o.side.name,
            quantity = o.quantity,
            limitPrice = o.limitPrice,
            createdAt = o.createdAt,
            reason = o.reason,
            inputValues = o.inputSnapshot.values,
            judgmentIds = o.inputSnapshot.judgmentIds,
            limits = o.limitsState.toView(),
            fillPrice = o.fill?.price,
            optimisticFill = o.fill?.optimistic,
        )

    private fun LimitsState.toView() =
        LimitsUsageView(
            date,
            ordersToday,
            maxOrdersPerDay,
            realizedPnlKrw,
            dailyLossKrw,
            holdings,
            maxHoldings,
            perSymbolMaxKrw,
            buysHalted,
        )
}
