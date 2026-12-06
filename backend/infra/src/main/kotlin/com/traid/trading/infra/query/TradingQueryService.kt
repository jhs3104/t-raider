package com.traid.trading.infra.query

import com.traid.trading.command.application.BacktestRecord
import com.traid.trading.command.application.BacktestResultStore
import com.traid.trading.command.application.EngineStatusStore
import com.traid.trading.command.application.KillSwitch
import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.application.PortfolioAssembler
import com.traid.trading.command.application.QuoteSource
import com.traid.trading.command.application.RuleStat
import com.traid.trading.command.application.SelectionStatus
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.repository.ClosedTradeRepository
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PendingFxRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.service.KillSwitchPolicyService
import com.traid.trading.command.domain.service.LimitCheckService
import com.traid.trading.command.domain.service.TradingDayService
import com.traid.trading.command.domain.vo.EngineKillReport
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.LimitsState
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.query.BacktestSummaryView
import com.traid.trading.query.ClosedTradeView
import com.traid.trading.query.EquityPointView
import com.traid.trading.query.LimitsUsageView
import com.traid.trading.query.MembershipView
import com.traid.trading.query.MoodGateView
import com.traid.trading.query.OrderView
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.PaperStatsView
import com.traid.trading.query.PathView
import com.traid.trading.query.PositionView
import com.traid.trading.query.RuleStatView
import com.traid.trading.query.ScanView
import com.traid.trading.query.SelectionView
import com.traid.trading.query.TradingQuery
import com.traid.trading.query.TradingStatusView
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Clock
import java.time.Duration
import java.time.Instant

class TradingQueryService(
    private val positions: PositionRepository,
    private val orders: OrderRepository,
    private val ledgers: DailyLedgerRepository,
    private val limits: TradingLimits,
    private val quotes: QuoteSource,
    private val killSwitch: KillSwitch,
    private val killStore: KillSwitchStore,
    private val pendingFx: PendingFxRepository,
    private val status: EngineStatusStore,
    private val backtests: BacktestResultStore,
    private val trades: ClosedTradeRepository,
    private val portfolios: PortfolioAssembler,
    private val clock: Clock,
) : TradingQuery {
    override fun positions(book: PaperBookView): List<PositionView> {
        val protective =
            orders
                .findByStatus(book.domain(), setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN))
                .filter { it.kind == OrderKind.PROTECTIVE }
                .groupBy { it.symbol }
        return positions.findAll(book.domain()).sortedBy { it.symbol.value }.map { p ->
            val last = quotes.lastPrice(p.symbol, p.market)?.price
            PositionView(
                book = p.book.view(),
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
                protectiveOrderPrice = protective[p.symbol]?.maxOfOrNull { it.limitPrice },
                exitPolicy = p.exitPolicy.name,
                stopPrice = p.stopPrice,
                targetPrice = p.targetPrice,
                trailing = p.trailing,
                highestClose = p.highestClose,
                maxHoldingTradingDays = p.maxHoldingTradingDays,
            )
        }
    }

    override fun orders(
        limit: Int,
        book: PaperBookView,
    ): List<OrderView> =
        orders
            .findCreatedSince(book.domain(), Instant.EPOCH)
            .sortedWith(compareByDescending<Order> { it.createdAt }.thenByDescending { it.id.value })
            .take(limit)
            .map(::toView)

    override fun limitsToday(book: PaperBookView): LimitsUsageView {
        val now = clock.instant()
        val ledger = ledgers.get(book.domain(), TradingDayService.of(now))
        val held = LimitCheckService.holdingsCount(portfolios.load(book.domain(), now))
        return LimitsUsageView(
            book,
            ledger.date,
            ledger.ordersSubmitted,
            limits.maxOrdersPerDay,
            ledger.realizedPnlKrw,
            limits.dailyLossKrw,
            held,
            limits.maxHoldings,
            limits.perSymbolMaxKrw,
            LimitCheckService.buysHalted(ledger, limits, pendingFx.unsettled(book.domain())),
        )
    }

    override fun status(): TradingStatusView {
        val ks = runCatching { killSwitch.state() }.getOrNull()
        val saved = status.find()
        val now = clock.instant()
        val age = saved?.heartbeatAt?.let { Duration.between(it, now).seconds }
        val engineAlive = age != null && age <= ALIVE_SECONDS
        val changedAt = runCatching { killStore.read()?.since }.getOrNull()
        val shown =
            KillSwitchPolicyService.displayed(
                ks,
                changedAt,
                saved?.let { EngineKillReport(it.killSwitch, it.lastCycleAt) },
                now,
                Duration.ofSeconds(ALIVE_SECONDS),
            )
        return TradingStatusView(
            mode = saved?.mode?.name ?: "UNKNOWN",
            heartbeatAt = saved?.heartbeatAt,
            heartbeatAgeSeconds = age,
            engineAlive = engineAlive,
            killLevel = shown.level.name,
            killSwitchStopped = shown.level != KillLevel.NONE,
            killSwitchSource = shown.source,
            killSwitchReason = shown.reason,
            requestedKillLevel = shown.requested.name,
            engineKillLevel = shown.engineObserved?.name,
            rulesVersion = saved?.rulesVersion,
            rulesHash = saved?.rulesHash,
            staleInputs = saved?.staleInputs ?: emptyMap(),
            tossConfigured = saved?.tossConfigured,
            entriesDisabledReason = disabledReason(saved?.entriesDisabledReason, saved?.selection),
            lastCycleAt = saved?.lastCycleAt,
            lastCycleSummary = saved?.lastCycleSummary,
            alerts = saved?.alerts ?: emptyList(),
            selection = saved?.selection?.let(::toView),
        )
    }

    private fun disabledReason(
        saved: String?,
        selection: SelectionStatus?,
    ): String? {
        val parts = mutableListOf<String>()
        saved?.let { parts += it }
        // 지난 순환의 사유를 지금 것처럼 보이지 않게, 순환이 90초 안에 있었을 때만 인용한다.
        val fresh = selection != null && Duration.between(selection.at, clock.instant()).seconds <= ALIVE_SECONDS
        if (selection != null && fresh) {
            selection.notEvaluated?.let { parts += "entries were not evaluated: $it" }
            if (selection.notEvaluated == null && selection.scope == "INDEX_MEMBERS") {
                selection.markets.filter { !it.usable }.forEach { m ->
                    m.reason?.let { parts += "entries disabled in ${m.market.name}: $it" }
                }
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private fun toView(s: SelectionStatus) =
        SelectionView(
            s.scope,
            s.at,
            s.markets.map { MembershipView(it.market, it.usable, it.reason, it.refreshedAt, it.memberCount) },
            s.candidates,
            s.maxCandidates,
            s.qualified,
            s.passedMembership,
            s.entered,
            s.rejected,
            s.rejections,
            s.notEvaluated,
            s.paths.map { p ->
                PathView(
                    p.id,
                    p.enabled,
                    p.candidates,
                    p.entered,
                    p.rejected,
                    p.rejections,
                    p.scans.map {
                        ScanView(
                            it.market,
                            it.barDate,
                            it.finished,
                            it.total,
                            it.scanned,
                            it.hits,
                            it.rejections,
                            it.finishedAt,
                        )
                    },
                )
            },
            s.moods.map { MoodGateView(it.market, it.state, it.sessionDate, it.messageId, it.factor, it.blockedReason) },
        )

    override fun paperStats(book: PaperBookView): PaperStatsView {
        val all = orders.findCreatedSince(book.domain(), Instant.EPOCH)
        val closed = trades.findAll(book.domain())
        return PaperStatsView(
            firstOrderAt = all.minOfOrNull { it.createdAt },
            ordersTotal = all.size,
            closedTrades = closed.size,
            netPnlKrw = closed.fold(BigDecimal.ZERO) { a, t -> a.add(t.netPnlKrw) },
            ordersWithoutRecord = all.count { it.ruleId.isBlank() || it.inputSnapshot.values.isEmpty() },
            pendingFxSettlements = pendingFx.unsettled(book.domain()).count,
        )
    }

    override fun closedTrades(book: PaperBookView): List<ClosedTradeView> =
        trades
            .findAll(book.domain())
            .sortedByDescending { it.exitAt }
            .map {
                ClosedTradeView(
                    it.book.view(),
                    it.symbol.value,
                    it.market,
                    it.quantity,
                    it.entryPrice,
                    it.exitPrice,
                    it.entryAt,
                    it.exitAt,
                    it.entryRuleId,
                    it.exitRuleId,
                    it.netPnlKrw,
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
                r.priceOnly,
                (if (r.priceOnly) PRICE_ONLY_NOTE else "Judgment-based rule set replayed over stored judgments.") + variantNote(r),
                r.result.ordersSubmitted,
                r.result.refusals,
                r.result.trades.map { t ->
                    ClosedTradeView(
                        t.book.view(),
                        t.symbol.value,
                        t.market,
                        t.quantity,
                        t.entryPrice,
                        t.exitPrice,
                        t.entryAt,
                        t.exitAt,
                        t.entryRuleId,
                        t.exitRuleId,
                        t.netPnlKrw,
                    )
                },
                r.result.equityCurve.map { EquityPointView(it.at, it.pnlKrw) },
                r.entryPaths,
                r.exitPolicy?.name,
                r.exitByPath.mapValues { it.value.name },
                r.chartFilter,
            )
        }

    private fun variantNote(r: BacktestRecord): String {
        if (r.entryPaths.isEmpty() && r.exitPolicy == null && r.exitByPath.isEmpty() && !r.chartFilter) return ""

        fun label(p: ExitPolicy) =
            when (p) {
                ExitPolicy.LEVEL -> "level exits (support stop, trailing stop, resistance target)"
                ExitPolicy.FIXED -> "fixed stop-loss and take-profit"
            }
        val exit =
            when {
                r.exitPolicy != null -> label(r.exitPolicy!!)
                r.exitByPath.isNotEmpty() -> r.exitByPath.entries.joinToString("; ") { "${it.key}: ${label(it.value)}" }
                else -> "unknown"
            }
        val filter = if (r.chartFilter) " Chart filter: on (judgment path only)." else ""
        return " Entry paths: ${r.entryPaths.joinToString(", ").ifEmpty { "none" }}. Exit policy: $exit.$filter"
    }

    private companion object {
        const val ALIVE_SECONDS = 90L
        const val PRICE_ONLY_NOTE =
            "PRICE-ONLY backtest: entries ignore AI judgments (close above the SMA only). " +
                "This is not evidence for the judgment-based rule."
    }

    private fun PaperBookView.domain(): PaperBook = PaperBook.valueOf(name)

    private fun PaperBook.view(): PaperBookView = PaperBookView.valueOf(name)

    private fun stat(s: RuleStat) = RuleStatView(s.ruleId, s.trades, s.wins, s.netPnlKrw)

    private fun toView(o: Order) =
        OrderView(
            id = o.id.value,
            book = o.book.view(),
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
            limits = o.limitsState.toView(o.book.view()),
            fillPrice = o.fill?.price,
            optimisticFill = o.fill?.optimistic,
            agentMessageIds = o.inputSnapshot.agentMessageIds,
        )

    override fun order(id: String): OrderView? =
        runCatching {
            com.traid.trading.command.domain.vo
                .OrderId(id)
        }.getOrNull()?.let { orders.find(it) }?.let(::toView)

    private fun LimitsState.toView(book: PaperBookView) =
        LimitsUsageView(
            book,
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
