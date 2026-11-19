package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.trading.command.domain.InputSnapshot
import com.traid.trading.command.domain.MarketSnapshot
import com.traid.trading.command.domain.Order
import com.traid.trading.command.domain.OrderId
import com.traid.trading.command.domain.OrderIntent
import com.traid.trading.command.domain.OrderKind
import com.traid.trading.command.domain.OrderRepository
import com.traid.trading.command.domain.OrderStatus
import com.traid.trading.command.domain.Position
import com.traid.trading.command.domain.PositionRepository
import com.traid.trading.command.domain.Resolution
import com.traid.trading.command.domain.RuleEvaluator
import com.traid.trading.command.domain.RuleSet
import com.traid.trading.command.domain.Side
import com.traid.trading.command.domain.Signals
import com.traid.trading.command.domain.SymbolSnapshot
import com.traid.trading.command.domain.TradingMode
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant

data class IntentResult(
    val ruleId: String,
    val symbol: Symbol,
    val outcome: String,
    val detail: String? = null,
)

data class CycleReport(
    val at: Instant,
    val killSwitchStopped: Boolean,
    val fillsApplied: Int,
    val reconciled: List<OrderId>,
    /** 대사로도 풀지 못한 주문. 사람이 봐야 한다. */
    val unresolved: List<OrderId>,
    val cancelled: List<OrderId>,
    val protectiveOrders: List<OrderId>,
    val intents: List<IntentResult>,
) {
    fun summary(): String =
        "stopped=$killSwitchStopped fills=$fillsApplied reconciled=${reconciled.size} unresolved=${unresolved.size} " +
            "cancelled=${cancelled.size} protective=${protectiveOrders.size} intents=${intents.size}"
}

/**
 * 엔진 한 번의 순환. 순서는 비상 정지 확인, 체결·대사, 보호 주문과 청산, 진입, 한도, 제출, 기록이다.
 * 주문은 모두 [OrderGateway]를 거친다. 이 클래스는 [Broker.submit]을 직접 부르지 않는다.
 */
class RunTradingCycle(
    private val rules: RuleSet,
    private val broker: Broker,
    private val gateway: OrderGateway,
    private val fillProcessor: FillProcessor,
    private val killSwitch: KillSwitch,
    private val quotes: QuoteSource,
    private val signals: SignalSource,
    private val watchlist: WatchlistSource,
    private val calendar: TradingCalendar,
    private val orders: OrderRepository,
    private val positions: PositionRepository,
    private val portfolios: PortfolioAssembler,
    private val statusStore: EngineStatusStore,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(RunTradingCycle::class.java)

    fun run(): CycleReport {
        val now = clock.instant()
        // 정지 상태를 읽지 못하면 정지로 본다.
        val ks = runCatching { killSwitch.state() }.getOrElse { KillSwitchState(true, "kill switch unreadable") }

        val fills = broker.pollFills().count { fillProcessor.apply(it) }
        val reconciled = mutableListOf<OrderId>()
        val unresolved = mutableListOf<OrderId>()
        reconcileOpenOrders(now, reconciled, unresolved)

        val cancelled = mutableListOf<OrderId>()
        val protective = mutableListOf<OrderId>()
        val results = mutableListOf<IntentResult>()

        if (ks.stopped) {
            // 신규 주문은 없다. 미체결 주문은 취소하지만 자동으로 팔지 않고, 손절 보호 주문은 그대로 둔다.
            cancelOrders(now, cancelled) { it.kind != OrderKind.PROTECTIVE_STOP }
            reconcileOpenOrders(now, reconciled, unresolved)
        } else {
            val ttl = rules.staleness
            cancelOrders(now, cancelled) { it.kind == OrderKind.ENTRY && it.createdAt.plus(ttl).isBefore(now) }
            ensureProtection(now, protective)
            val snapshot = buildSnapshot(now)
            val signalInput = Signals(signals.judgments(now.minus(rules.staleness), now), signals.nasdaqChangePct(now))
            val intents = RuleEvaluator.evaluate(rules, snapshot, signalInput, portfolios.load(now), now)
            for (intent in intents) results += submit(intent)
        }

        val report = CycleReport(now, ks.stopped, fills, reconciled, unresolved.distinct(), cancelled, protective, results)
        statusStore.save(EngineStatus(TradingMode.PAPER, ks, now, report.summary()))
        return report
    }

    private fun submit(intent: OrderIntent): IntentResult =
        when (val outcome = gateway.submit(intent)) {
            is SubmitOutcome.Sent -> IntentResult(intent.ruleId, intent.symbol, "SENT")
            is SubmitOutcome.Refused -> IntentResult(intent.ruleId, intent.symbol, "REFUSED", outcome.reason.name)
            is SubmitOutcome.BrokerRejected -> IntentResult(intent.ruleId, intent.symbol, "BROKER_REJECTED", outcome.order.reason)
            is SubmitOutcome.Unknown -> IntentResult(intent.ruleId, intent.symbol, "UNKNOWN")
        }

    /** 체결 알림을 놓쳤거나 응답이 없던 주문을 증권사 조회로 맞춘다. */
    private fun reconcileOpenOrders(
        now: Instant,
        reconciled: MutableList<OrderId>,
        unresolved: MutableList<OrderId>,
    ) {
        for (order in orders.findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN))) {
            val st = runCatching { broker.find(order.id) }.getOrNull()
            if (st == null) {
                // 증권사가 모른다. 맹목적으로 다시 내거나 지우지 않고 남겨 두어 사람에게 알린다.
                if (order.status == OrderStatus.UNKNOWN) unresolved += order.id
                continue
            }
            when (st.status) {
                BrokerOrderStatus.OPEN ->
                    if (order.status ==
                        OrderStatus.UNKNOWN
                    ) {
                        save(order.resolve(Resolution.StillOpen, now), reconciled)
                    }
                BrokerOrderStatus.FILLED -> st.fill?.let { if (fillProcessor.apply(it)) reconciled += order.id }
                BrokerOrderStatus.CANCELLED -> close(order, Resolution.Cancelled(st.reason ?: "cancelled at broker"), now, reconciled)
                BrokerOrderStatus.REJECTED -> close(order, Resolution.Rejected(st.reason ?: "rejected at broker"), now, reconciled)
            }
        }
    }

    private fun close(
        order: Order,
        resolution: Resolution,
        now: Instant,
        reconciled: MutableList<OrderId>,
    ) {
        val next =
            when {
                order.status == OrderStatus.UNKNOWN -> order.resolve(resolution, now)
                resolution is Resolution.Cancelled -> order.cancel(now, resolution.reason)
                resolution is Resolution.Rejected -> order.reject(now, resolution.reason)
                else -> return
            }
        save(next, reconciled)
    }

    private fun save(
        order: Order,
        into: MutableList<OrderId>,
    ) {
        orders.save(order)
        into += order.id
    }

    private fun cancelOrders(
        now: Instant,
        cancelled: MutableList<OrderId>,
        which: (Order) -> Boolean,
    ) {
        for (order in orders.findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN)).filter(which)) {
            val result = runCatching { broker.cancel(order.id) }.getOrNull()
            if (result == BrokerCancelResult.Cancelled) {
                cancelled += order.id
                // UNKNOWN은 대사가 상태를 정한다.
                if (order.status == OrderStatus.SUBMITTED) orders.save(order.cancel(now, "cancelled by engine"))
            }
        }
    }

    /** 보유 종목마다 손절 보호 주문을 하나씩 둔다. 없으면 만든다. */
    private fun ensureProtection(
        now: Instant,
        created: MutableList<OrderId>,
    ) {
        val live =
            orders
                .findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN))
                .filter { it.kind == OrderKind.PROTECTIVE_STOP }
                .map { it.symbol }
                .toSet()
        for (position in positions.findAll().sortedBy { it.symbol.value }) {
            if (position.symbol in live) continue
            val stop = RuleEvaluator.protectiveStopPrice(rules, position)
            val last = quotes.lastPrice(position.symbol, position.market)?.price ?: position.avgCost
            val fx = if (position.market == Market.US) quotes.usdKrw() else BigDecimal.ONE
            val intent =
                OrderIntent(
                    ruleId = RuleEvaluator.PROTECTIVE_STOP,
                    kind = OrderKind.PROTECTIVE_STOP,
                    symbol = position.symbol,
                    market = position.market,
                    side = Side.SELL,
                    quantity = position.quantity,
                    limitPrice = stop,
                    lastPrice = last,
                    notionalKrw = stop.multiply(BigDecimal(position.quantity)).multiply(fx),
                    snapshot = protectiveSnapshot(now, position, stop),
                    protects = position.entryOrderId,
                )
            val outcome = gateway.submit(intent)
            if (outcome is SubmitOutcome.Sent) {
                created += outcome.order.id
            } else {
                log.warn(
                    "protective order for {} not placed: {}",
                    position.symbol,
                    outcome,
                )
            }
        }
    }

    private fun protectiveSnapshot(
        now: Instant,
        position: Position,
        stop: BigDecimal,
    ) = InputSnapshot(
        now,
        sortedMapOf(
            "avgCost" to position.avgCost.toPlainString(),
            "stopPrice" to stop.toPlainString(),
            "stopLossPct" to rules.exit.stopLossPct.toPlainString(),
            "protects" to position.entryOrderId.value,
            "ruleSetVersion" to rules.version,
        ),
    )

    private fun buildSnapshot(now: Instant): MarketSnapshot {
        val open =
            Market.entries
                .filter { MarketSessions.status(it, now) { d -> calendar.isTradingDay(it, d) } == SessionStatus.OPEN }
                .toSet()
        val listed = watchlist.watchlist()
        val held = positions.findAll().map { Instrument(it.symbol, it.market, it.symbol.value) }
        val closesCount = maxOf(rules.entry.smaDays, (rules.exit.maxHoldingTradingDays ?: 0) + 1)
        val symbols = LinkedHashMap<Symbol, SymbolSnapshot>()
        for (inst in (listed + held).filter { it.market in open }.distinctBy { it.symbol }) {
            val q = quotes.lastPrice(inst.symbol, inst.market) ?: continue
            val today = MarketSessions.tradingDateOf(inst.market, now)
            symbols[inst.symbol] =
                SymbolSnapshot(inst.symbol, inst.market, q.price, q.at, quotes.dailyCloses(inst.symbol, inst.market, today, closesCount))
        }
        return MarketSnapshot(now, symbols, listed.filter { it.market in open }.map { it.symbol }.toSet(), quotes.usdKrw())
    }
}
