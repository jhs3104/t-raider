package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.service.CandidateSelectorService
import com.traid.trading.command.domain.service.FxService
import com.traid.trading.command.domain.service.MarketTrendGateService
import com.traid.trading.command.domain.service.RuleEvaluatorService
import com.traid.trading.command.domain.service.TeamFenceService
import com.traid.trading.command.domain.service.TrailingStopService
import com.traid.trading.command.domain.vo.EntrySelection
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.MarketSnapshot
import com.traid.trading.command.domain.vo.MarketTrendDecision
import com.traid.trading.command.domain.vo.NewsGateInputs
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.Resolution
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SymbolSnapshot
import com.traid.trading.command.domain.vo.TeamAction
import com.traid.trading.command.domain.vo.TeamDecisionInput
import com.traid.trading.command.domain.vo.TeamFenceOutcome
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

data class IntentResult(
    val ruleId: String,
    val symbol: Symbol,
    val outcome: String,
    val detail: String? = null,
)

data class CycleReport(
    val at: Instant,
    val killLevel: KillLevel,
    val fillsApplied: Int,
    val reconciled: List<OrderId>,
    val unresolved: List<OrderId>,
    val cancelled: List<OrderId>,
    val protectiveOrders: List<OrderId>,
    val intents: List<IntentResult>,
    /** 한 단계가 실패해도 나머지 단계는 계속 돈다. */
    val failures: List<String> = emptyList(),
    val alerts: List<String> = emptyList(),
    val selection: SelectionStatus? = null,
    val raisedStops: List<String> = emptyList(),
) {
    val killSwitchStopped: Boolean get() = killLevel != KillLevel.NONE

    fun summary(): String =
        "kill=$killLevel fills=$fillsApplied reconciled=${reconciled.size} unresolved=${unresolved.size} " +
            "cancelled=${cancelled.size} protective=${protectiveOrders.size} intents=${intents.size} failures=${failures.size}" +
            if (failures.isEmpty()) "" else " [${failures.joinToString("; ")}]"
}

/**
 * 순서: 비상 정지 확인, 취소, 체결·대사, 보호 주문과 청산, 진입, 한도, 제출, 기록.
 * 정지 단계의 취소는 체결을 가져오기 전에 한다(정지를 읽은 뒤 진입이 체결되어 보호 없이 남지 않게).
 * 입력이 실패하면 빈 입력으로 이어 가서 청산과 보호 주문은 계속 평가한다.
 * 주문은 모두 [OrderGateway]를 거친다. 이 클래스는 [Broker.submit]을 직접 부르지 않는다.
 * 규칙으로 사고파는 장부는 RULES뿐이다. 비상 정지의 취소, 체결·대사, 보호 주문은 두 장부 모두에 한다(ADR-0037).
 * 추적 손절은 RULES 장부에만 건다. TEAM 장부는 팀 결정을 울타리([TeamFenceService])에 거쳐 사고, 보호 손절·최대 보유·팀의 sell로만 판다.
 */
class RunTradingCycle(
    private val rules: RuleSet,
    private val broker: Broker,
    private val gateway: OrderGateway,
    private val fillProcessor: FillProcessor,
    private val killSwitch: KillSwitch,
    private val quotes: QuoteSource,
    private val judgmentSource: JudgmentSource,
    private val watchlist: WatchlistSource,
    private val calendar: TradingCalendar,
    private val orders: OrderRepository,
    private val positions: PositionRepository,
    private val portfolios: PortfolioAssembler,
    private val statusStore: EngineStatusStore,
    private val clock: Clock,
    /** 읽지 못하면 막힌 것으로 본다. 막혀도 청산과 보호 주문은 계속 돈다. */
    private val entryGate: EntryGate,
    private val fxSettler: FxSettler,
    private val standingAlerts: () -> List<String> = { emptyList() },
    /** DB 계약 뷰 `trading_index_member_v`로만 읽는다. */
    private val membership: IndexMembershipSource = IndexMembershipSource { IndexMembership.EMPTY },
    private val onCandidates: (List<Instrument>) -> Unit = {},
    private val limits: TradingLimits = TradingLimits(),
    private val breakoutScanner: BreakoutScanner? = if (rules.breakout.enabled) BreakoutScanner(rules, quotes, calendar) else null,
    /** DB 계약 뷰 `trading_opinion_v`로만 읽는다(ADR-0021). */
    private val opinionSource: OpinionSource = OpinionSource.NONE,
    /** DB 계약 뷰 `trading_mood_v`로만 읽는다(ADR-0021). */
    private val moodSource: MoodSource = MoodSource.NONE,
    /** 백테스트만 넘긴다(ADR-0024 2절). 운영 엔진은 넘기지 않으므로 `rebound.enabled`가 true여도 반등 경로로 주문하지 않는다. 엔진에 연결하려면 ADR을 따로 쓴다. */
    private val reboundScanner: ReboundScanner? = null,
    /** ADR-0035 2단계. 돌파 훑기와 같은 탐지기 설정, 같은 완결 봉 날짜([CompletedBarDate])를 쓴다. */
    private val pullbackScanner: PullbackScanner? = if (rules.pullback.enabled) PullbackScanner(rules, quotes, calendar) else null,
    /** 시장 추세 관문(설계 4절)이 읽는 지수 종가. 없으면 관문이 켜졌을 때 모든 시장이 닫힌다(모르면 사지 않는다). */
    private val indexCloses: IndexCloseSource? = null,
    /** 뉴스 관문(ADR-0035 3단계)의 판정. 없으면 관문이 켜졌을 때 사지 않는다. 의견은 [opinionSource]로 읽는다. */
    private val recentJudgments: RecentJudgmentSource? = null,
    private val newsGateBlocks: NewsGateBlockStore = NewsGateBlockStore.NONE,
    /** DB 계약 뷰 `trading_team_decision_v`로만 읽는다(ADR-0037). `team.enabled`가 false면 읽지 않는다. */
    private val teamDecisions: TeamDecisionSource = TeamDecisionSource.NONE,
) {
    private val log = LoggerFactory.getLogger(RunTradingCycle::class.java)

    private val closesCount =
        maxOf(
            rules.entry.smaDays,
            if (rules.opinion.enabled) rules.opinion.smaDays else 0,
            (rules.exit.maxHoldingTradingDays ?: 0) + 1,
            if (rules.breakout.enabled) {
                rules.breakout.maxHoldingTradingDays +
                    1
            } else {
                0
            },
            if (reboundScanner != null) rules.rebound.maxHoldingTradingDays + 1 else 0,
            if (pullbackScanner != null) rules.pullback.maxHoldingTradingDays + 1 else 0,
        )

    /** 완결 일봉은 같은 날짜 안에서 다시 받지 않는다(ADR-0024: 차트 거름망이 순환마다 토스를 부르지 않게). 받지 못했거나 빈 결과는 기억하지 않는다. */
    private val completedCandles = HashMap<Symbol, Pair<LocalDate, List<com.traid.trading.command.domain.vo.DailyCandle>>>()

    private class Run {
        val failures = mutableListOf<String>()
        val alerts = mutableListOf<String>()
        val reconciled = mutableListOf<OrderId>()
        val unresolved = mutableListOf<OrderId>()
        val cancelled = mutableListOf<OrderId>()
        val protective = mutableListOf<OrderId>()
        val results = mutableListOf<IntentResult>()
        var fills = 0
        var selection: SelectionStatus? = null
        val raised = mutableListOf<String>()

        var members: IndexMembership = IndexMembership.EMPTY
        var teamPath: PathStatus? = null
    }

    private class Evaluated(
        val selection: EntrySelection,
        val evaluatorRejections: Map<String, Int>,
        val breakoutRejections: Map<String, Int>,
        val opinionRejections: Map<String, Int> = emptyMap(),
        val moodDecisions: Map<Market, com.traid.trading.command.domain.vo.MoodDecision> = emptyMap(),
        val opinionReadFailed: Boolean = false,
        val moods: List<com.traid.trading.command.domain.vo.MoodInput> = emptyList(),
        val reboundRejections: Map<String, Int> = emptyMap(),
        val pullbackRejections: Map<String, Int> = emptyMap(),
    )

    private fun <T> Run.guarded(
        step: String,
        fallback: T,
        block: () -> T,
    ): T =
        try {
            block()
        } catch (e: Exception) {
            failures += "$step: ${e.javaClass.simpleName}"
            log.warn("cycle step '{}' failed: {}", step, e.javaClass.simpleName)
            fallback
        }

    fun run(): CycleReport {
        val now = clock.instant()
        val r = Run()
        // 정지 상태를 읽지 못하면 전체 정지로 본다.
        val ks =
            runCatching { killSwitch.state() }.getOrElse {
                r.failures += "killSwitch: unreadable"
                KillSwitchState(KillLevel.HALT, "kill switch unreadable", now, "unreadable")
            }

        // 1. 정지 단계의 취소가 가장 먼저다. 체결을 가져오기 전에 한다.
        when (ks.level) {
            KillLevel.HALT -> r.guarded("cancelAll", Unit) { cancelOrders(r, now) { true } }
            KillLevel.PAUSE_ENTRIES -> r.guarded("cancelEntries", Unit) { cancelOrders(r, now) { it.kind == OrderKind.ENTRY } }
            KillLevel.NONE -> {
                val ttl = rules.staleness
                r.guarded("cancelExpired", Unit) {
                    cancelOrders(r, now) { it.kind == OrderKind.ENTRY && it.createdAt.plus(ttl).isBefore(now) }
                }
            }
        }

        // 장부 정리라서 정지 중에도 한다.
        r.guarded("settleFx", 0) { fxSettler.settle() }

        if (ks.level != KillLevel.HALT) {
            // 2. 체결과 대사. 전체 정지 중에는 체결을 가져오지 않는다(모의 보호 주문이 발동하지 않는다).
            val polled = r.guarded("pollFills", emptyList()) { broker.pollFills() }
            for (f in polled) r.guarded("applyFill ${f.fillId}", Unit) { if (fillProcessor.apply(f)) r.fills++ }
            r.guarded("reconcile", Unit) { reconcileOpenOrders(r, now) }
            // 2-1. 추적 손절: 손절은 올리기만 한다. 주문으로 옮기는 일은 다음 보호 주문 단계가 한다.
            r.guarded("trailStops", Unit) { raiseTrailingStops(r, now) }
            // 3. 보호 주문. 전체 정지에서 풀린 뒤 첫 순환이 가장 먼저 빠진 보호 주문을 다시 건다.
            r.guarded("protection", Unit) { ensureProtection(r, now) }
            // 4. 후보 선정, 규칙 평가, 제출.
            val entriesBlocked =
                ks.level == KillLevel.PAUSE_ENTRIES ||
                    r.guarded("entryGate", "entry gate unreadable") { entryGate.blockedReason() } != null
            var evaluation: Evaluated? = null
            val intents =
                r.guarded("evaluate", emptyList<OrderIntent>()) {
                    val judgments = r.guarded("judgments", emptyList()) { judgmentSource.judgments(now.minus(rules.staleness), now) }
                    val nasdaq = r.guarded("nasdaq", null) { judgmentSource.nasdaqChangePct(now) }
                    val portfolio = portfolios.load(PaperBook.RULES, now)
                    val open = openMarkets(now)
                    // 의견이나 분위기를 읽지 못하면 "없음"으로 본다. 의견 경로와 exit.opinion_sell만 멈추고 나머지는 그대로 돈다.
                    val opinionsOn = rules.opinion.enabled && !rules.priceOnly
                    // ADR-0032: 진입 경로가 꺼져 있어도 청산 규칙이 켜져 있으면 읽는다. 진입에는 opinionsOn일 때만 쓴다.
                    val sellExitOn = rules.exit.opinionSellMinProbability != null && !rules.priceOnly
                    val opinionFailures = r.failures.size
                    val opinions =
                        if (opinionsOn || sellExitOn) {
                            r.guarded(
                                "opinions",
                                emptyList(),
                            ) { opinionSource.opinions(now.minus(rules.staleness), now) }
                        } else {
                            emptyList()
                        }
                    val moods =
                        if (opinionsOn &&
                            rules.moodGate.enabled
                        ) {
                            r.guarded("moods", emptyList()) { moodSource.moods(now) }
                        } else {
                            emptyList()
                        }
                    val readFailed = opinionsOn && r.failures.size > opinionFailures
                    val base =
                        withRebounds(
                            r,
                            withBreakouts(r, chooseCandidates(r, judgments, open, now), portfolio, open, now).let { sel ->
                                r.guarded("pullbacks", sel) { withPullbacks(r, sel, portfolio, open, now) }
                            },
                            portfolio,
                            open,
                            now,
                        )
                    val selection = if (opinionsOn) withOpinions(r, base, opinions, portfolio, open, now) else base
                    onCandidates(selection.candidates.map { Instrument(it.symbol, it.market, it.name) })
                    val snapshot = buildSnapshot(r, now, open, selection, base)
                    val inputs =
                        RuleInputs(
                            selection.judgments,
                            nasdaq,
                            selection.breakouts,
                            selection.opinions,
                            moods,
                            selection.rebounds,
                            exitOpinions = if (sellExitOn) opinions else emptyList(),
                            pullbacks = selection.pullbacks,
                            marketTrend =
                                if (rules.marketTrendGate.enabled) {
                                    r.guarded(
                                        "marketTrend",
                                        emptyMap(),
                                    ) { marketTrend(r, now) }
                                } else {
                                    emptyMap()
                                },
                            // 후보가 없으면 진입 주문도 없으므로 읽지 않는다. 읽지 못하면 null이고 관문이 닫힌다.
                            newsGate =
                                if (rules.entryNewsGate.enabled && snapshot.entryCandidates.isNotEmpty()) {
                                    r.guarded<NewsGateInputs?>("newsGate", null) { newsGateInputs(r, snapshot.entryCandidates, now) }
                                } else {
                                    null
                                },
                        )
                    val evaluated = RuleEvaluatorService.evaluateDetailed(rules, snapshot, inputs, portfolio, now, limits)
                    r.failures += evaluated.newsGateErrors.map { "newsGate $it" }
                    // 어차피 사지 않는 동안(PAUSE_ENTRIES, EntryGate)에는 관문이 막은 것이 아니므로 남기지 않는다.
                    if (!entriesBlocked) {
                        for (block in evaluated.newsGateBlocks) {
                            r.guarded("newsGateBlock ${block.intent.symbol.value}", Unit) { newsGateBlocks.record(block) }
                        }
                    }
                    evaluation =
                        Evaluated(
                            selection,
                            evaluated.entryRejections,
                            evaluated.breakoutRejections,
                            evaluated.opinionRejections,
                            evaluated.moodDecisions,
                            readFailed,
                            moods,
                            evaluated.reboundRejections,
                            evaluated.pullbackRejections,
                        )
                    evaluated.intents
                }
            val allowed = if (entriesBlocked) intents.filter { it.kind != OrderKind.ENTRY } else intents
            val entryOutcomes = mutableListOf<IntentResult>()
            for (intent in allowed) {
                r.guarded("submit ${intent.symbol.value}", Unit) {
                    val result = submit(r, intent, now)
                    r.results += result
                    if (intent.kind == OrderKind.ENTRY) entryOutcomes += result
                }
            }
            // 돌파 훑기는 순환의 맨 끝에서 한다. 신규 진입이 막힌 동안에는 훑지 않는다.
            val scanner = breakoutScanner
            if (scanner != null && !entriesBlocked) r.guarded("breakoutScan", Unit) { scanner.advance(r.members, now) }
            // 5. TEAM 장부(ADR-0037 3단계). RULES 장부의 주문이 끝난 뒤에 한다.
            r.guarded("team", Unit) { runTeamBook(r, now, entriesBlocked) }
            val pullbacks = pullbackScanner
            if (pullbacks != null && !entriesBlocked) r.guarded("pullbackScan", Unit) { pullbacks.advance(r.members, now) }
            // 반등 훑기는 백테스트에만 있다.
            val rebounds = reboundScanner
            if (rebounds != null && !entriesBlocked) r.guarded("reboundScan", Unit) { rebounds.advance(r.members, now) }
            val ev = evaluation
            r.selection =
                if (ev == null) {
                    notEvaluated("the evaluation step failed in this cycle", now)
                } else {
                    val blocked = if (entriesBlocked) intents.filter { it.kind == OrderKind.ENTRY } else emptyList()
                    r.guarded<SelectionStatus?>("selectionStatus", null) { selectionStatus(ev, entryOutcomes, blocked, now) }
                        ?: notEvaluated("the selection status could not be computed", now)
                }
            r.teamPath?.let { team -> r.selection = r.selection?.let { it.copy(paths = it.paths + team) } }
        } else {
            // 전체 정지에서는 규칙을 평가하지 않는다. 지난 순환의 선정 결과를 현재인 것처럼 남기지 않는다.
            r.selection = notEvaluated("kill switch is HALT: entries are not evaluated", now)
        }
        r.guarded("alerts", Unit) { collectAlerts(r) }
        r.guarded("standingAlerts", Unit) { r.alerts += standingAlerts() }

        val report =
            CycleReport(
                now,
                ks.level,
                r.fills,
                r.reconciled,
                r.unresolved.distinct(),
                r.cancelled,
                r.protective,
                r.results,
                r.failures,
                r.alerts.distinct(),
                r.selection,
                r.raised,
            )
        statusStore.save(EngineStatus(gateway.mode, ks, now, report.summary(), alerts = report.alerts, selection = report.selection))
        return report
    }

    private fun submit(
        r: Run,
        intent: OrderIntent,
        now: Instant,
    ): IntentResult {
        // 청산·보호 주문이 거절되기를 되풀이하면 멈춘다(한 시간에 MAX_REJECTS번).
        if (intent.kind != OrderKind.ENTRY) {
            val rejected =
                orders
                    .findCreatedSince(now.minus(REJECT_WINDOW))
                    .count {
                        it.book == intent.book && it.symbol == intent.symbol && it.kind == intent.kind && it.status == OrderStatus.REJECTED
                    }
            if (rejected >= MAX_REJECTS) {
                r.alerts += "order ${intent.ruleId} for ${intent.symbol.value} rejected $rejected times in the last hour; not retried"
                return IntentResult(intent.ruleId, intent.symbol, "BACKOFF", "rejected $rejected times")
            }
        }
        return when (val outcome = gateway.submit(intent)) {
            is SubmitOutcome.Sent -> IntentResult(intent.ruleId, intent.symbol, "SENT")
            is SubmitOutcome.Refused -> IntentResult(intent.ruleId, intent.symbol, "REFUSED", outcome.reason.name)
            is SubmitOutcome.BrokerRejected -> IntentResult(intent.ruleId, intent.symbol, "BROKER_REJECTED", outcome.order.reason)
            is SubmitOutcome.Unknown -> IntentResult(intent.ruleId, intent.symbol, "UNKNOWN")
        }
    }

    private fun collectAlerts(r: Run) {
        orders.findByStatus(setOf(OrderStatus.UNKNOWN)).forEach { r.alerts += "UNKNOWN order ${it.id} (${it.symbol.value}) is unresolved" }
        r.failures.forEach { r.alerts += "cycle step failed: $it" }
        val waiting = fxSettler.waiting()
        if (waiting > 0) {
            r.alerts += "$waiting fill(s) wait for the exchange rate (KRW amounts pending; new buys are halted while a loss is pending)"
        }
    }

    private fun reconcileOpenOrders(
        r: Run,
        now: Instant,
    ) {
        for (order in orders.findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN))) {
            when (val found = runCatching { broker.find(order.id) }.getOrDefault(BrokerLookup.Error)) {
                // 조회가 실패했다. UNKNOWN은 UNKNOWN으로 둔다.
                BrokerLookup.Error -> if (order.status == OrderStatus.UNKNOWN) r.unresolved += order.id
                // 증권사가 모른다고 답했으니 주문은 도착하지 않았다. 끝난 상태로 풀어서 보호 주문이 다시 걸리게 한다.
                BrokerLookup.NotFound -> close(r, order, Resolution.Cancelled("never arrived at broker"), now)
                is BrokerLookup.Found -> {
                    val st = found.state
                    when (st.status) {
                        BrokerOrderStatus.OPEN ->
                            if (order.status == OrderStatus.UNKNOWN) save(r, order.resolve(Resolution.StillOpen, now))
                        BrokerOrderStatus.FILLED -> st.fill?.let { if (fillProcessor.apply(it)) r.reconciled += order.id }
                        BrokerOrderStatus.CANCELLED -> close(r, order, Resolution.Cancelled(st.reason ?: "cancelled at broker"), now)
                        BrokerOrderStatus.REJECTED -> close(r, order, Resolution.Rejected(st.reason ?: "rejected at broker"), now)
                    }
                }
            }
        }
    }

    private fun close(
        r: Run,
        order: Order,
        resolution: Resolution,
        now: Instant,
    ) {
        val next =
            when {
                order.status == OrderStatus.UNKNOWN -> order.resolve(resolution, now)
                resolution is Resolution.Cancelled -> order.cancel(now, resolution.reason)
                resolution is Resolution.Rejected -> order.reject(now, resolution.reason)
                else -> return
            }
        save(r, next)
    }

    private fun save(
        r: Run,
        order: Order,
    ) {
        orders.save(order)
        r.reconciled += order.id
    }

    private fun cancelOrders(
        r: Run,
        now: Instant,
        which: (Order) -> Boolean,
    ) {
        for (order in orders.findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN)).filter(which)) {
            val result = runCatching { broker.cancel(order.id) }.getOrNull()
            if (result == BrokerCancelResult.Cancelled) {
                r.cancelled += order.id
                // UNKNOWN은 대사가 상태를 정한다.
                if (order.status == OrderStatus.SUBMITTED) orders.save(order.cancel(now, "cancelled by engine"))
            } else if (result is BrokerCancelResult.NotCancellable) {
                // 이미 체결됐을 수 있다. 정지 중에는 체결을 기록만 하고, 빠진 보호 주문은 풀린 뒤에 다시 건다.
                val found = runCatching { broker.find(order.id) }.getOrNull()
                if (found is BrokerLookup.Found && found.state.status == BrokerOrderStatus.FILLED) {
                    found.state.fill?.let { if (fillProcessor.apply(it)) r.fills++ }
                }
            }
        }
    }

    /**
     * 손절이 올라가면 새 보호 주문을 먼저 내고, 받아들여진 뒤에야 옛 주문을 취소한다. 그래서 보호가 끊기는 순간이 없다.
     * 잠깐 두 주문이 함께 살아 있을 수 있고, 한쪽이 체결되면 [FillProcessor]가 나머지를 취소한다.
     */
    private fun ensureProtection(
        r: Run,
        now: Instant,
    ) {
        val live =
            orders
                .findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN))
                .filter { it.kind == OrderKind.PROTECTIVE }
                .groupBy { it.book to it.symbol }
        for (position in positions.findAll().sortedWith(compareBy({ it.book }, { it.symbol.value }))) {
            val existing = live[position.book to position.symbol].orEmpty()
            val action =
                RuleEvaluatorService.protectiveAction(
                    rules,
                    position,
                    existing.map { RuleEvaluatorService.LiveProtective(it.id, it.status == OrderStatus.UNKNOWN, it.limitPrice) },
                )
            val desired = RuleEvaluatorService.protectiveOrderPrice(rules, position)
            when (action) {
                is RuleEvaluatorService.ProtectiveAction.Keep ->
                    r.guarded("protect ${position.symbol.value}", Unit) {
                        cancelProtectives(existing, action.cancel, now, "extra protective order; a higher one is live")
                    }
                RuleEvaluatorService.ProtectiveAction.Place -> placeProtective(r, position, emptyList(), emptyList(), desired, now)
                is RuleEvaluatorService.ProtectiveAction.Replace -> placeProtective(r, position, existing, action.cancel, desired, now)
            }
        }
    }

    private fun placeProtective(
        r: Run,
        position: Position,
        existing: List<Order>,
        cancel: List<OrderId>,
        desired: BigDecimal,
        now: Instant,
    ) {
        r.guarded("protect ${position.symbol.value}", Unit) {
            val last = runCatching { quotes.lastPrice(position.symbol, position.market)?.price }.getOrNull() ?: position.avgCost
            // 보호 주문은 환율에 기대지 않는다. 못 받으면 null로 두고 fxMissing을 기록한다(1로 채우지 않는다).
            val fx: BigDecimal? = runCatching { FxService.rate(position.market) { quotes.usdKrw() } }.getOrNull()
            val intent = RuleEvaluatorService.protectiveOrder(rules, position, last, fx, now)
            val outcome = submit(r, intent, now)
            if (outcome.outcome == "SENT") {
                val before = existing.map { it.id }.toSet()
                orders
                    .findByStatus(position.book, setOf(OrderStatus.SUBMITTED))
                    .filter { it.kind == OrderKind.PROTECTIVE && it.symbol == position.symbol && it.id !in before }
                    .forEach { r.protective += it.id }
                // 취소가 안 되면(이미 체결 등) 다음 순환의 체결·대사가 정리한다.
                cancelProtectives(existing, cancel, now, "replaced by a protective order at ${desired.toPlainString()}")
            } else {
                log.warn("protective order for {} not placed: {}", position.symbol, outcome.outcome)
            }
        }
    }

    private fun cancelProtectives(
        existing: List<Order>,
        ids: List<OrderId>,
        now: Instant,
        reason: String,
    ) {
        for (old in existing.filter { it.id in ids }) {
            if (runCatching { broker.cancel(old.id) }.getOrNull() == BrokerCancelResult.Cancelled) orders.save(old.cancel(now, reason))
        }
    }

    /** 손절은 올라가기만 한다. 주문으로 옮기는 일은 [ensureProtection]이 한다(그 사이에 죽어도 다음 순환이 같은 일을 한다). */
    private fun raiseTrailingStops(
        r: Run,
        now: Instant,
    ) {
        for (p in positions.findAll(PaperBook.RULES).filter { it.exitPolicy == ExitPolicy.LEVEL }.sortedBy { it.symbol.value }) {
            // 종목마다 따로 가둔다. 한 종목이 실패해도 다른 종목의 손절은 올라간다.
            r.guarded("trail ${p.symbol.value}", Unit) {
                val today = MarketSessions.tradingDateOf(p.market, now)
                val closes = quotes.dailyCloses(p.symbol, p.market, today, closesCount)
                val next = TrailingStopService.update(rules.levelExits, p, closes) ?: return@guarded
                positions.save(next)
                if (next.stopPrice!!.compareTo(p.stopPrice) != 0) r.raised += p.symbol.value
            }
        }
    }

    /**
     * TEAM 장부(ADR-0037 6절). 최대 보유 청산은 팀이 꺼져 있어도 TEAM 보유 종목에 돈다(진입 멈춤이어도 청산은 한다).
     * 팀 결정은 `team.enabled`일 때 읽고 울타리를 거쳐 주문 게이트로 간다. 진입이 막혔으면(PAUSE_ENTRIES, EntryGate)
     * RULES처럼 신규 매수만 내지 않고, 팀의 sell과 최대 보유 연장은 그대로 한다.
     */
    private fun runTeamBook(
        r: Run,
        now: Instant,
        entriesBlocked: Boolean,
    ) {
        val team = rules.team
        val held = positions.findAll(PaperBook.TEAM)
        val decide = team.enabled
        if (held.isEmpty() && !decide) return
        val open = openMarkets(now)
        var portfolio = portfolios.load(PaperBook.TEAM, now)
        val exited = mutableSetOf<Pair<Market, Symbol>>()

        fun snapshotOf(
            symbol: Symbol,
            market: Market,
            closes: Int,
        ): SymbolSnapshot? =
            r.guarded("team quote ${symbol.value}", null) {
                val q = quotes.lastPrice(symbol, market) ?: return@guarded null
                val bars =
                    if (closes > 0) {
                        quotes.dailyCloses(symbol, market, MarketSessions.tradingDateOf(market, now), closes)
                    } else {
                        emptyList()
                    }
                SymbolSnapshot(symbol, market, q.price, q.at, bars)
            }

        // 보유 기간을 세려면 진입 뒤의 완결 일봉이 모두 있어야 한다(늘린 최대 보유까지).
        fun closesFor(p: Position) = (p.maxHoldingTradingDays ?: team.maxHoldingTradingDays) + 1

        for (p in held.sortedBy { it.symbol.value }) {
            if (p.market !in open) continue
            r.guarded("team maxHolding ${p.symbol.value}", Unit) {
                val snap = snapshotOf(p.symbol, p.market, closesFor(p)) ?: return@guarded
                val intent = TeamFenceService.maxHoldingExit(team, limits, p, snap, portfolio, rules.version, now) ?: return@guarded
                val result = submit(r, intent, now)
                r.results += result
                // 나가지 않은 청산(거절·멈춤) 뒤에는 같은 종목의 팀 결정을 막지 않는다.
                if (result.outcome == "SENT" || result.outcome == "UNKNOWN") exited += p.market to p.symbol
            }
        }
        if (!decide) return

        // 같은 종목에 유효한 결정이 겹치면 가장 늦게 정한 것만 쓴다(ADR-0038 4절).
        val decisions = TeamFenceService.latestPerSymbol(teamDecisions.decisions(now))
        val reasons = linkedMapOf<String, Int>()
        val outcomes = mutableListOf<IntentResult>()
        if (decisions.isNotEmpty()) {
            if (exited.isNotEmpty()) portfolio = portfolios.load(PaperBook.TEAM, now)
            // 거절된 주문도 같은 결정 항목을 다시 쓰지 않게 막는다(같은 판정을 다시 쓰지 않는 RULES와 같은 방식).
            val used =
                orders
                    .findCreatedSince(PaperBook.TEAM, decisions.minOf { it.decidedAt })
                    .mapNotNull { o ->
                        val v = o.inputSnapshot.values
                        val id = v[PlanKeys.TEAM_DECISION_ID] ?: return@mapNotNull null
                        val seq = v[PlanKeys.TEAM_DECISION_SEQ] ?: return@mapNotNull null
                        TeamDecisionInput.keyOf(id, seq)
                    }.toMutableSet()
            val buys = decisions.filter { it.action == TeamAction.BUY }
            val inScope: (Market, Symbol) -> Boolean = if (buys.isEmpty()) ({ _, _ -> false }) else teamScope(r, now)
            val usd =
                if (buys.any { it.market == Market.US }) r.guarded<BigDecimal?>("team usdKrw", null) { quotes.usdKrw() } else null
            for (d in decisions) {
                if ((d.market to d.symbol) in exited) {
                    reasons.add(Rejection.ALREADY_HELD_OR_OPEN)
                    continue
                }
                r.guarded("team decision ${d.key}", Unit) {
                    val position = portfolio.position(d.market, d.symbol)
                    val needsCloses = position != null && d.action != TeamAction.SELL
                    val snap = snapshotOf(d.symbol, d.market, if (needsCloses) closesFor(position!!) else 0)
                    val fx = if (d.market == Market.KR) BigDecimal.ONE else usd
                    val outcome =
                        TeamFenceService.decide(
                            team,
                            limits,
                            d,
                            portfolio,
                            inScope(d.market, d.symbol),
                            d.market in open,
                            snap,
                            fx,
                            used,
                            rules.version,
                            now,
                        )
                    when (outcome) {
                        is TeamFenceOutcome.Submit -> {
                            if (entriesBlocked && outcome.intent.kind == OrderKind.ENTRY) {
                                reasons.add(StatusReason.ENTRIES_BLOCKED)
                                return@guarded
                            }
                            val result = submit(r, outcome.intent, now)
                            r.results += result
                            outcomes += result
                            used += d.key
                            log.info("team decision {} {} {}: {}", d.key, d.action, d.symbol.value, result.outcome)
                            portfolio = portfolios.load(PaperBook.TEAM, now)
                        }
                        is TeamFenceOutcome.Extend -> {
                            positions.save(outcome.position)
                            log.info(
                                "team decision {} keeps {}: max holding {} -> {}",
                                d.key,
                                d.symbol.value,
                                outcome.fromDays,
                                outcome.toDays,
                            )
                            portfolio = portfolios.load(PaperBook.TEAM, now)
                        }
                        is TeamFenceOutcome.Rejected -> {
                            reasons.add(outcome.reason)
                            if (outcome.reason != Rejection.TEAM_DECISION_USED && loggedTeamRejections.add("${d.key}:${outcome.reason}")) {
                                log.info(
                                    "team decision {} {} {} rejected: {} {}",
                                    d.key,
                                    d.action,
                                    d.symbol.value,
                                    outcome.reason,
                                    outcome.detail ?: "",
                                )
                            }
                        }
                        TeamFenceOutcome.NoOrder -> Unit
                    }
                }
            }
            if (loggedTeamRejections.size > MAX_LOGGED_TEAM_REJECTIONS) loggedTeamRejections.clear()
        }
        val entered = reasons.addOutcomes(outcomes)
        r.teamPath = PathStatus(TEAM_PATH_ID, team.enabled, decisions.size, entered, reasons.values.sum(), reasons.sorted())
    }

    /** 엔진과 같은 대상 종목(ADR-0037 6절). 읽지 못하면 아무것도 대상이 아니다(사지 않는다). */
    private fun teamScope(
        r: Run,
        now: Instant,
    ): (Market, Symbol) -> Boolean {
        val members =
            if (rules.scope == TradingScope.INDEX_MEMBERS) {
                r.guarded("team membership", IndexMembership.EMPTY) { membership.read() }
            } else {
                IndexMembership.EMPTY
            }
        val listed =
            if (rules.scope == TradingScope.WATCHLIST) {
                r.guarded("team watchlist", emptyList<Instrument>()) { watchlist.watchlist() }
            } else {
                emptyList()
            }
        return CandidateSelectorService.scope(rules, members, listed, now)
    }

    private fun notEvaluated(
        reason: String,
        now: Instant,
    ) = SelectionStatus(
        scope = rules.scope.name,
        at = now,
        markets = emptyList(),
        candidates = emptyList(),
        maxCandidates = rules.selection.maxCandidates,
        qualified = 0,
        passedMembership = 0,
        entered = 0,
        rejected = 0,
        rejections = emptyMap(),
        notEvaluated = reason,
    )

    private fun openMarkets(now: Instant): Set<Market> =
        Market.entries
            .filter { m ->
                MarketSessions.status(m, now) { d -> runCatching { calendar.isTradingDay(m, d) }.getOrDefault(isWeekday(d)) } ==
                    SessionStatus.OPEN
            }.toSet()

    private fun chooseCandidates(
        r: Run,
        allJudgments: List<JudgmentInput>,
        open: Set<Market>,
        now: Instant,
    ): EntrySelection {
        val judgments = if (rules.entry.enabled) allJudgments else emptyList()
        return when (rules.scope) {
            TradingScope.WATCHLIST -> {
                val listed =
                    if (rules.entry.enabled) {
                        r.guarded(
                            "watchlist",
                            emptyList<Instrument>(),
                        ) { watchlist.watchlist() }
                    } else {
                        emptyList()
                    }
                CandidateSelectorService.selectWatchlist(rules, judgments, listed, now, open)
            }
            TradingScope.INDEX_MEMBERS -> {
                // 구성 종목을 못 읽으면 없는 것으로 본다. 신규 진입만 막히고 청산은 돈다.
                val members = r.guarded("membership", IndexMembership.EMPTY) { membership.read() }
                r.members = members
                if (rules.priceOnly && rules.entry.enabled) {
                    CandidateSelectorService.selectByWeight(rules, members, now, open)
                } else {
                    CandidateSelectorService.select(rules, judgments, members, now, open)
                }
            }
        }
    }

    /** ADR-0021 10절: 후보 상한은 세 경로가 같이 쓰고 의견 경로는 맨 뒤에 채운다. */
    private fun withOpinions(
        r: Run,
        selection: EntrySelection,
        opinions: List<com.traid.trading.command.domain.vo.OpinionInput>,
        portfolio: Portfolio,
        open: Set<Market>,
        now: Instant,
    ): EntrySelection {
        val usable = CandidateSelectorService.usableOpinions(rules, opinions, now)
        if (usable.isEmpty()) return selection
        val listed =
            if (rules.scope ==
                TradingScope.WATCHLIST
            ) {
                r.guarded("watchlist", emptyList<Instrument>()) { watchlist.watchlist() }
            } else {
                emptyList()
            }
        val withList =
            if (rules.scope == TradingScope.WATCHLIST && !rules.entry.enabled) {
                selection.copy(
                    candidates =
                        listed
                            .filter { it.market in open }
                            .sortedBy { it.symbol.value }
                            .map {
                                com.traid.trading.command.domain.vo
                                    .EntryCandidate(it.symbol, it.market, it.name, null, null, null)
                            },
                )
            } else {
                selection
            }
        return CandidateSelectorService.addOpinions(rules, withList, usable, r.members, listed, now, open) {
            portfolio.position(it.market, it.symbol) != null ||
                portfolio.hasOpenBuy(it.market, it.symbol) ||
                portfolio.hasOpenSell(it.market, it.symbol) ||
                portfolio.isUnresolved(it.market, it.symbol)
        }
    }

    private fun withBreakouts(
        r: Run,
        selection: EntrySelection,
        portfolio: Portfolio,
        open: Set<Market>,
        now: Instant,
    ): EntrySelection {
        val scanner = breakoutScanner
        if (scanner == null || !rules.breakout.enabled || rules.scope != TradingScope.INDEX_MEMBERS) return selection
        val hits = scanner.hits(now)
        if (hits.isEmpty()) return selection
        return CandidateSelectorService.addBreakouts(rules, selection, hits, r.members, now, open) {
            portfolio.position(it.market, it.symbol) != null ||
                portfolio.hasOpenBuy(it.market, it.symbol) ||
                portfolio.hasOpenSell(it.market, it.symbol) ||
                portfolio.isUnresolved(it.market, it.symbol)
        }
    }

    private fun withPullbacks(
        r: Run,
        selection: EntrySelection,
        portfolio: Portfolio,
        open: Set<Market>,
        now: Instant,
    ): EntrySelection {
        val scanner = pullbackScanner
        if (scanner == null || !rules.pullback.enabled || rules.scope != TradingScope.INDEX_MEMBERS) return selection
        val hits = scanner.hits(now)
        if (hits.isEmpty()) return selection
        return CandidateSelectorService.addPullbacks(rules, selection, hits, r.members, now, open) {
            portfolio.position(it.market, it.symbol) != null ||
                portfolio.hasOpenBuy(it.market, it.symbol) ||
                portfolio.hasOpenSell(it.market, it.symbol) ||
                portfolio.isUnresolved(it.market, it.symbol)
        }
    }

    /** 시장마다 마지막 완결 지수 일봉으로 관문을 정한다. 지수 종가를 읽지 못하면 그 시장은 닫힌다(설계 4절, fail closed). */
    private fun marketTrend(
        r: Run,
        now: Instant,
    ): Map<Market, MarketTrendDecision> =
        Market.entries.associateWith { market ->
            val completed = CompletedBarDate.of(market, now, calendar)
            val closes =
                r.guarded("indexCloses ${market.name}", emptyList()) {
                    indexCloses?.closes(market, completed.plusDays(1), rules.marketTrendGate.smaDays).orEmpty()
                }
            MarketTrendGateService.decide(rules.marketTrendGate, closes, completed)
        }

    private fun newsGateInputs(
        r: Run,
        candidates: Set<Symbol>,
        now: Instant,
    ): NewsGateInputs {
        val source = checkNotNull(recentJudgments) { "no recent judgment source" }
        val from = now.minus(rules.entryNewsGate.window)
        // 완결일을 모르는 시장은 빠지고, 그 시장의 일봉 신호 없는 후보만 관문이 닫힌다.
        val barDates =
            Market.entries
                .mapNotNull { m ->
                    r.guarded<LocalDate?>("completedBarDate ${m.name}", null) { CompletedBarDate.of(m, now, calendar) }?.let {
                        m to
                            it
                    }
                }.toMap()
        return NewsGateInputs(
            source.recentJudgments(from, now),
            opinionSource.opinions(from, now),
            newsGateBlocks.blocked(candidates),
            barDates,
        )
    }

    private fun withRebounds(
        r: Run,
        selection: EntrySelection,
        portfolio: Portfolio,
        open: Set<Market>,
        now: Instant,
    ): EntrySelection {
        val scanner = reboundScanner
        if (scanner == null || !rules.rebound.enabled || rules.scope != TradingScope.INDEX_MEMBERS) return selection
        val hits = scanner.hits(now)
        if (hits.isEmpty()) return selection
        return CandidateSelectorService.addRebounds(rules, selection, hits, r.members, now, open) {
            portfolio.position(it.market, it.symbol) != null ||
                portfolio.hasOpenBuy(it.market, it.symbol) ||
                portfolio.hasOpenSell(it.market, it.symbol) ||
                portfolio.isUnresolved(it.market, it.symbol)
        }
    }

    private fun selectionStatus(
        ev: Evaluated,
        entryOutcomes: List<IntentResult>,
        blockedIntents: List<OrderIntent>,
        now: Instant,
    ): SelectionStatus {
        val sel = ev.selection
        val breakoutId = rules.breakout.id
        val opinionId = rules.opinion.id
        // 반등 경로는 백테스트에만 있다. 운영 엔진에서는 이 ID로 나오는 주문도, 상태의 경로 항목도 없다. 눌림목은 규칙이 켰을 때만 있다.
        val reboundId = rules.rebound.id.takeIf { reboundScanner != null }
        val pullbackId = rules.pullback.id.takeIf { pullbackScanner != null }
        val otherPaths = setOfNotNull(breakoutId, opinionId, reboundId, pullbackId)
        val judgmentOutcomes = entryOutcomes.filter { it.ruleId !in otherPaths }
        val breakoutOutcomes = entryOutcomes.filter { it.ruleId == breakoutId }
        val opinionOutcomes = entryOutcomes.filter { it.ruleId == opinionId }
        val reasons = linkedMapOf<String, Int>()
        sel.rejections.forEach { (k, v) -> reasons.add(k, v) }
        ev.evaluatorRejections.filterKeys { it != Rejection.NOT_CANDIDATE }.forEach { (k, v) -> reasons.add(k, v) }
        val entered = reasons.addOutcomes(judgmentOutcomes)
        reasons.add(StatusReason.ENTRIES_BLOCKED, blockedIntents.count { it.ruleId !in otherPaths })
        val rejected = reasons.values.sum()

        val opinionOnly =
            sel.candidates.count { c ->
                sel.opinions.any { it.symbol == c.symbol } &&
                    sel.breakouts.none { it.symbol == c.symbol } &&
                    sel.pullbacks.none { it.symbol == c.symbol } &&
                    sel.rebounds.none { it.symbol == c.symbol }
            }
        val judgmentCandidates =
            sel.candidates.size - sel.breakouts.size - sel.pullbacks.size - sel.rebounds.size -
                if (rules.scope == TradingScope.INDEX_MEMBERS) opinionOnly else 0
        val judgmentPath =
            PathStatus(rules.entry.id, rules.entry.enabled, judgmentCandidates, entered, rejected, reasons.sorted())
        val breakoutReasons = linkedMapOf<String, Int>()
        sel.breakoutRejections.forEach { (k, v) -> breakoutReasons.add(k, v) }
        ev.breakoutRejections.filterKeys { it != Rejection.NOT_CANDIDATE }.forEach { (k, v) -> breakoutReasons.add(k, v) }
        val breakoutEntered = breakoutReasons.addOutcomes(breakoutOutcomes)
        breakoutReasons.add(StatusReason.ENTRIES_BLOCKED, blockedIntents.count { it.ruleId == breakoutId })
        val breakoutPath =
            PathStatus(
                breakoutId,
                rules.breakout.enabled,
                sel.breakouts.size,
                breakoutEntered,
                breakoutReasons.values.sum(),
                breakoutReasons.sorted(),
                breakoutScanner?.status().orEmpty(),
            )
        val opinionReasons = linkedMapOf<String, Int>()
        sel.opinionRejections.forEach { (k, v) -> opinionReasons.add(k, v) }
        ev.opinionRejections.forEach { (k, v) -> opinionReasons.add(k, v) }
        if (ev.opinionReadFailed) opinionReasons.add(StatusReason.OPINION_INPUT_UNREADABLE)
        val opinionEntered = opinionReasons.addOutcomes(opinionOutcomes)
        opinionReasons.add(StatusReason.ENTRIES_BLOCKED, blockedIntents.count { it.ruleId == opinionId })
        val opinionPath =
            PathStatus(
                opinionId,
                rules.opinion.enabled,
                sel.opinions.size,
                opinionEntered,
                opinionReasons.values.sum(),
                opinionReasons.sorted(),
            )
        return SelectionStatus(
            scope = rules.scope.name,
            at = now,
            markets = sel.markets.map { MembershipStatus(it.market, it.usable, it.reason, it.refreshedAt, it.memberCount) },
            candidates = sel.candidates.map { it.symbol.value },
            maxCandidates = rules.selection.maxCandidates,
            qualified = sel.qualified,
            passedMembership = sel.passedMembership,
            entered = entered,
            rejected = rejected,
            rejections = reasons.sorted(),
            paths =
                listOf(judgmentPath, breakoutPath, opinionPath) +
                    listOfNotNull(pullbackPath(ev, entryOutcomes, blockedIntents), reboundPath(ev, entryOutcomes, blockedIntents)),
            moods = moodStatuses(ev, now),
        )
    }

    private fun pullbackPath(
        ev: Evaluated,
        entryOutcomes: List<IntentResult>,
        blockedIntents: List<OrderIntent>,
    ): PathStatus? {
        val scanner = pullbackScanner ?: return null
        val id = rules.pullback.id
        val reasons = linkedMapOf<String, Int>()
        ev.selection.pullbackRejections.forEach { (k, v) -> reasons.add(k, v) }
        ev.pullbackRejections.filterKeys { it != Rejection.NOT_CANDIDATE }.forEach { (k, v) -> reasons.add(k, v) }
        val entered = reasons.addOutcomes(entryOutcomes.filter { it.ruleId == id })
        reasons.add(StatusReason.ENTRIES_BLOCKED, blockedIntents.count { it.ruleId == id })
        return PathStatus(
            id,
            rules.pullback.enabled,
            ev.selection.pullbacks.size,
            entered,
            reasons.values.sum(),
            reasons.sorted(),
            scanner.status(),
        )
    }

    private fun reboundPath(
        ev: Evaluated,
        entryOutcomes: List<IntentResult>,
        blockedIntents: List<OrderIntent>,
    ): PathStatus? {
        val scanner = reboundScanner ?: return null
        val id = rules.rebound.id
        val reasons = linkedMapOf<String, Int>()
        ev.selection.reboundRejections.forEach { (k, v) -> reasons.add(k, v) }
        ev.reboundRejections.filterKeys { it != Rejection.NOT_CANDIDATE }.forEach { (k, v) -> reasons.add(k, v) }
        val entered = reasons.addOutcomes(entryOutcomes.filter { it.ruleId == id })
        reasons.add(StatusReason.ENTRIES_BLOCKED, blockedIntents.count { it.ruleId == id })
        return PathStatus(
            id,
            rules.rebound.enabled,
            ev.selection.rebounds.size,
            entered,
            reasons.values.sum(),
            reasons.sorted(),
            scanner.status(),
        )
    }

    private fun moodStatuses(
        ev: Evaluated,
        now: Instant,
    ): List<MoodStatus> {
        if (!rules.moodGate.enabled || !rules.opinion.enabled) return emptyList()
        return Market.entries.map { m ->
            val d =
                ev.moodDecisions[m]
                    ?: com.traid.trading.command.domain.service.MoodGatePolicyService
                        .decide(rules.moodGate, rules.opinion.id, m, ev.moods, now)
            MoodStatus(
                market = m,
                state = d.mood?.state?.name ?: "UNAVAILABLE",
                sessionDate = d.mood?.sessionDate,
                messageId = d.mood?.id,
                factor = d.factor,
                blockedReason = d.reason,
            )
        }
    }

    private fun MutableMap<String, Int>.add(
        reason: String,
        n: Int = 1,
    ) {
        if (n > 0) this[reason] = (this[reason] ?: 0) + n
    }

    private fun MutableMap<String, Int>.addOutcomes(outcomes: List<IntentResult>): Int {
        var entered = 0
        for (o in outcomes) {
            when (o.outcome) {
                "SENT" -> entered++
                "REFUSED" -> add(StatusReason.LIMIT_PREFIX + (o.detail ?: "unknown"))
                "BROKER_REJECTED" -> add(StatusReason.BROKER_REJECTED)
                else -> add("order_" + o.outcome.lowercase())
            }
        }
        return entered
    }

    private fun Map<String, Int>.sorted(): Map<String, Int> = entries.sortedByDescending { it.value }.associate { it.key to it.value }

    private fun buildSnapshot(
        r: Run,
        now: Instant,
        open: Set<Market>,
        selection: EntrySelection,
        beforeOpinions: EntrySelection = selection,
    ): MarketSnapshot {
        val candidates = selection.candidates.map { Instrument(it.symbol, it.market, it.name) }
        val held = positions.findAll(PaperBook.RULES).map { Instrument(it.symbol, it.market, it.symbol.value) }
        val openOrders =
            orders
                .findByStatus(PaperBook.RULES, OrderStatus.entries.filter { it.open }.toSet())
                .map { Instrument(it.symbol, it.market, it.symbol.value) }
        val targets = (candidates + held + openOrders).filter { it.market in open }.distinctBy { it.symbol }
        // 환율을 못 받으면 보유 중인 미국 종목(청산 평가용)만 남기고 나머지 미국 종목은 건너뛴다.
        val usd = if (targets.any { it.market == Market.US }) r.guarded<BigDecimal?>("usdKrw", null) { quotes.usdKrw() } else null
        // 청산은 환율 없이 평가한다. 진입 후보는 금액을 정할 수 없어 건너뛴다.
        val heldSymbols = held.map { it.symbol }.toSet()
        val breakoutSymbols =
            (selection.breakouts.map { it.symbol } + selection.pullbacks.map { it.symbol } + selection.rebounds.map { it.symbol }).toSet()
        val opinionOnlySymbols = candidates.map { it.symbol }.toSet() - beforeOpinions.candidates.map { it.symbol }.toSet()
        val opinionSymbols = selection.opinions.map { it.symbol }.toSet()
        val judgmentSymbols = candidates.map { it.symbol }.toSet() - breakoutSymbols - opinionOnlySymbols
        val symbols = LinkedHashMap<Symbol, SymbolSnapshot>()
        for (inst in targets) {
            if (inst.market == Market.US && usd == null && inst.symbol !in heldSymbols) continue
            r.guarded("snapshot ${inst.symbol.value}", Unit) {
                val q = quotes.lastPrice(inst.symbol, inst.market) ?: return@guarded
                val today = MarketSessions.tradingDateOf(inst.market, now)
                val closes =
                    r.guarded(
                        "closes ${inst.symbol.value}",
                        emptyList(),
                    ) { quotes.dailyCloses(inst.symbol, inst.market, today, closesCount) }
                val candles =
                    if ((rules.judgmentNeedsCandles && inst.symbol in judgmentSymbols) ||
                        (rules.opinionNeedsCandles && inst.symbol in opinionSymbols)
                    ) {
                        r.guarded("candles ${inst.symbol.value}", emptyList()) { completedCandlesOf(inst, today) }
                    } else {
                        emptyList()
                    }
                symbols[inst.symbol] = SymbolSnapshot(inst.symbol, inst.market, q.price, q.at, closes, candles)
            }
        }
        return MarketSnapshot(
            now,
            symbols,
            candidates.filter { it.market in open }.map { it.symbol }.toSet(),
            usd,
            breakoutSymbols,
            opinionOnlySymbols,
        )
    }

    private fun completedCandlesOf(
        inst: Instrument,
        today: LocalDate,
    ): List<com.traid.trading.command.domain.vo.DailyCandle> {
        completedCandles[inst.symbol]?.let { (date, candles) -> if (date == today) return candles }
        val candles = quotes.dailyCandles(inst.symbol, inst.market, today, rules.breakout.lookbackBars)
        // 공급자가 전일 일봉을 아직 내지 않았으면 기억하지 않고 다음 순환에서 다시 받는다(DailyBarScanner의 STALE_BAR와 같은 기준).
        if (candles.isNotEmpty() &&
            candles.last().date == previousTradingDay(inst.market, today)
        ) {
            completedCandles[inst.symbol] = today to candles
        }
        // 시장마다 날짜가 하루 어긋날 수 있어 이틀보다 오래된 것만 버린다.
        completedCandles.values.removeIf { it.first.isBefore(today.minusDays(MEMO_DAYS)) }
        return candles
    }

    private fun previousTradingDay(
        market: Market,
        today: LocalDate,
    ): LocalDate {
        var d = today.minusDays(1)
        repeat(MAX_HOLIDAY_RUN) {
            if (runCatching { calendar.isTradingDay(market, d) }.getOrDefault(isWeekday(d))) return d
            d = d.minusDays(1)
        }
        return d
    }

    private fun isWeekday(d: LocalDate) = d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY

    private val loggedTeamRejections = LinkedHashSet<String>()

    private companion object {
        const val TEAM_PATH_ID = "team"
        const val MAX_LOGGED_TEAM_REJECTIONS = 10_000
        const val MAX_REJECTS = 3
        const val MEMO_DAYS = 2L

        const val MAX_HOLIDAY_RUN = 10
        val REJECT_WINDOW: Duration = Duration.ofHours(1)
    }
}
