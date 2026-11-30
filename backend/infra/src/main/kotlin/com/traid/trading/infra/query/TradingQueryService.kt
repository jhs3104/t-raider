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
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.query.BacktestSummaryView
import com.traid.trading.query.ClosedTradeView
import com.traid.trading.query.EquityPointView
import com.traid.trading.query.LimitsUsageView
import com.traid.trading.query.MembershipView
import com.traid.trading.query.MoodGateView
import com.traid.trading.query.OrderView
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

/** 화면용 조회 구현. 도메인과 저장소 타입을 알기 때문에 infra에 둔다. 화면에는 query 패키지의 View만 나간다. */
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
    override fun positions(): List<PositionView> {
        val protective =
            orders
                .findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN))
                .filter { it.kind == OrderKind.PROTECTIVE }
                .groupBy { it.symbol }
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
                // 살아 있는 보호 주문이 둘이면(손절을 올리는 중) 높은 쪽이 먼저 발동하는 가격이다.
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

    override fun orders(limit: Int): List<OrderView> =
        orders
            .findCreatedSince(Instant.EPOCH)
            .sortedWith(compareByDescending<Order> { it.createdAt }.thenByDescending { it.id.value })
            .take(limit)
            .map(::toView)

    override fun limitsToday(): LimitsUsageView {
        val now = clock.instant()
        val ledger = ledgers.get(TradingDayService.of(now))
        // 주문 기록과 같은 계산(보유 + 살아 있는 매수 주문)을 쓴다.
        val held = LimitCheckService.holdingsCount(portfolios.load(now))
        return LimitsUsageView(
            ledger.date,
            ledger.ordersSubmitted,
            limits.maxOrdersPerDay,
            ledger.realizedPnlKrw,
            limits.dailyLossKrw,
            held,
            limits.maxHoldings,
            limits.perSymbolMaxKrw,
            LimitCheckService.buysHalted(ledger, limits, pendingFx.unsettled()),
        )
    }

    override fun status(): TradingStatusView {
        val ks = runCatching { killSwitch.state() }.getOrNull()
        val saved = status.find()
        val now = clock.instant()
        val age = saved?.heartbeatAt?.let { Duration.between(it, now).seconds }
        val engineAlive = age != null && age <= ALIVE_SECONDS
        // 요청(DB와 정지 파일)과 엔진이 최근 순환에서 본 단계를 따로 구하고, 우선순위는 도메인이 정한다.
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

    /** 구성 종목이 없거나 낡은 시장은 신규 진입을 하지 않는다. 그 이유를 엔진이 남긴 이유에 붙여서 보인다. */
    private fun disabledReason(
        saved: String?,
        selection: SelectionStatus?,
    ): String? {
        val parts = mutableListOf<String>()
        saved?.let { parts += it }
        // 지난 순환의 사유를 지금 것처럼 보이지 않는다: 순환이 90초 안에 있었을 때만 인용한다.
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

    override fun paperStats(): PaperStatsView {
        val all = orders.findCreatedSince(Instant.EPOCH)
        val closed = trades.findAll()
        return PaperStatsView(
            firstOrderAt = all.minOfOrNull { it.createdAt },
            ordersTotal = all.size,
            closedTrades = closed.size,
            netPnlKrw = closed.fold(BigDecimal.ZERO) { a, t -> a.add(t.netPnlKrw) },
            ordersWithoutRecord = all.count { it.ruleId.isBlank() || it.inputSnapshot.values.isEmpty() },
            pendingFxSettlements = pendingFx.unsettled().count,
        )
    }

    override fun closedTrades(): List<ClosedTradeView> =
        trades
            .findAll()
            .sortedByDescending { it.exitAt }
            .map {
                ClosedTradeView(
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

    /** 이 실행이 쓴 진입 경로와 청산 방식. 판정 경로는 가격만 볼 때 "종가 > 이동평균"이 된다. 변형 기능 이전의 기록은 덧붙일 것이 없다. */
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
            agentMessageIds = o.inputSnapshot.agentMessageIds,
        )

    override fun order(id: String): OrderView? =
        runCatching {
            com.traid.trading.command.domain.vo
                .OrderId(id)
        }.getOrNull()?.let { orders.find(it) }?.let(::toView)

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
