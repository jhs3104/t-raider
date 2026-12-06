package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.NewsGateBlock
import com.traid.trading.command.domain.vo.NewsGateBlockedCandidate
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.TeamDecisionInput
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

fun bd(s: String) = BigDecimal(s)

fun BrokerLookup.state(): BrokerOrderState? = (this as? BrokerLookup.Found)?.state

val SAMSUNG = Symbol("005930")

class FakeQuotes : QuoteSource {
    val prices = HashMap<Symbol, BigDecimal>()
    val closes = HashMap<Symbol, List<DailyClose>>()
    var fx: BigDecimal = bd("1400")
    var clock: SteppingClock? = null

    override fun lastPrice(
        symbol: Symbol,
        market: Market,
    ): Quote? {
        priceCalls += symbol
        return prices[symbol]?.let { Quote(it, clock?.instant() ?: Instant.EPOCH) }
    }

    val priceCalls = mutableListOf<Symbol>()

    override fun dailyCloses(
        symbol: Symbol,
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyClose> {
        check(symbol !in closesFail) { "closes down for ${symbol.value}" }
        return (closes[symbol] ?: emptyList()).filter { it.date.isBefore(before) }.takeLast(count)
    }

    val closesFail = mutableSetOf<Symbol>()

    val candles = HashMap<Symbol, List<DailyCandle>>()

    val candleCalls = mutableListOf<Symbol>()

    var onCandles: (Symbol) -> Unit = {}

    var leakFormingBar = false

    var candlesFail = false

    override fun dailyCandles(
        symbol: Symbol,
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyCandle> {
        candleCalls += symbol
        onCandles(symbol)
        check(!candlesFail) { "candles down" }
        val all = candles[symbol] ?: emptyList()
        return (if (leakFormingBar) all else all.filter { it.date.isBefore(before) }).takeLast(count)
    }

    var fxAt: Instant? = null

    var fxFails = false

    override fun usdKrwQuote(): Quote {
        check(!fxFails) { "fx down" }
        return Quote(fx, fxAt ?: clock?.instant() ?: Instant.EPOCH)
    }
}

class LeakyJudgments(
    val all: MutableList<JudgmentInput> = mutableListOf(),
    var nasdaq: IndicatorReading? = null,
) : JudgmentSource {
    override fun judgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput> = all.toList()

    override fun nasdaqChangePct(asOf: Instant): IndicatorReading? = nasdaq
}

class PointInTimeJudgments(
    val all: MutableList<JudgmentInput> = mutableListOf(),
) : JudgmentSource,
    RecentJudgmentSource {
    override fun judgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput> = all.filter { !it.decidedAt.isBefore(notBefore) && !it.decidedAt.isAfter(asOf) }

    var recentBroken = false

    override fun recentJudgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput> {
        check(!recentBroken) { "view unreadable" }
        return judgments(notBefore, asOf)
    }

    override fun nasdaqChangePct(asOf: Instant): IndicatorReading? = null
}

/** JdbcNewsGateBlockStore처럼 같은 시장·종목·완결일은 처음 것 하나만 남긴다. */
class InMemoryNewsGateBlocks : NewsGateBlockStore {
    val records = mutableListOf<NewsGateBlock>()
    var calls = 0
    var readBroken = false

    override fun record(block: NewsGateBlock) {
        calls++
        if (records.none {
                it.intent.market == block.intent.market && it.intent.symbol == block.intent.symbol && it.barDate == block.barDate
            }
        ) {
            records += block
        }
    }

    override fun blocked(symbols: Collection<Symbol>): List<NewsGateBlockedCandidate> {
        check(!readBroken) { "table unreadable" }
        return records
            .filter { it.intent.symbol in symbols }
            .map { NewsGateBlockedCandidate(it.intent.market, it.intent.symbol, it.barDate, it.reason) }
    }
}

enum class SpyMode { NORMAL, TIMEOUT_AFTER_DELIVERY, TIMEOUT_LOST, THROW, REJECT }

class SpyBroker(
    private val delegate: Broker,
) : Broker by delegate {
    val submits = mutableListOf<BrokerOrderRequest>()
    val cancels = mutableListOf<OrderId>()

    val events = mutableListOf<String>()
    var mode = SpyMode.NORMAL

    var findFails = false

    override fun find(orderId: OrderId): BrokerLookup = if (findFails) BrokerLookup.Error else delegate.find(orderId)

    override fun submit(request: BrokerOrderRequest): BrokerSubmitResult {
        submits += request
        events += "submit:${request.kind}:${request.limitPrice.toPlainString()}"
        return when (mode) {
            SpyMode.NORMAL -> delegate.submit(request)
            SpyMode.TIMEOUT_AFTER_DELIVERY -> {
                delegate.submit(request)
                BrokerSubmitResult.Timeout
            }
            SpyMode.TIMEOUT_LOST -> BrokerSubmitResult.Timeout
            SpyMode.THROW -> error("connection reset")
            SpyMode.REJECT -> BrokerSubmitResult.Rejected("insufficient funds")
        }
    }

    override fun cancel(orderId: OrderId): BrokerCancelResult {
        cancels += orderId
        events += "cancel:${orderId.value}"
        return delegate.cancel(orderId)
    }
}

/** 2026-11-19(목) 10:00 KST에서 시작한다. */
class Rig(
    val rules: RuleSet = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.WATCHLIST),
    val limits: TradingLimits = TradingLimits(),
    start: Instant = Instant.parse("2026-11-19T01:00:00Z"),
    val judgmentSource: JudgmentSource = PointInTimeJudgments(),
    /** 백테스트에서만 반등 훑기(ADR-0024)를 붙인다. 운영 엔진은 붙이지 않는다(기본값). */
    backtestRebound: Boolean = false,
    /** 시장 추세 관문의 지수 종가. 없으면 관문이 켜졌을 때 사지 않는다. 눌림목 훑기는 규칙이 켜면 순환이 만든다. */
    indexCloses: IndexCloseSource? = null,
    /** 뉴스 관문(ADR-0035 3단계)이 읽는 판정. 기본은 [judgmentSource]다. */
    recentJudgments: RecentJudgmentSource? = judgmentSource as? RecentJudgmentSource,
) {
    val clock = SteppingClock(start)
    val quotes = FakeQuotes().also { it.clock = clock }
    val store = InMemoryTradingStore()
    val paper = PaperBroker(quotes, rules.costs, clock)
    val broker = SpyBroker(paper)
    var killed = false

    var pauseOnly = false
    var killSwitchBroken = false

    /** null이 아니면 EntryGate가 신규 진입을 막는다. */
    var entryGateReason: String? = null
    val watch = mutableListOf(Instrument(SAMSUNG, Market.KR, "삼성전자"))

    var members: IndexMembership = IndexMembership.EMPTY
    val candidateHints = mutableListOf<List<Instrument>>()

    val opinions = mutableListOf<com.traid.trading.command.domain.vo.OpinionInput>()
    val moods = mutableListOf<com.traid.trading.command.domain.vo.MoodInput>()
    var opinionsBroken = false
    val newsGateBlocks = InMemoryNewsGateBlocks()

    /** 계약 뷰 `trading_team_decision_v`처럼 [asOf]에 쓸 수 있는 결정(decidedAt <= asOf < validUntil)만 낸다. */
    val teamDecisions = mutableListOf<TeamDecisionInput>()
    var teamDecisionReads = 0
    private var seq = 0
    val portfolios = PortfolioAssembler(store.positions, store.orders)
    private val killSwitch =
        KillSwitch {
            if (killSwitchBroken) error("db down")
            KillSwitchState(
                if (!killed) {
                    KillLevel.NONE
                } else if (pauseOnly) {
                    KillLevel.PAUSE_ENTRIES
                } else {
                    KillLevel.HALT
                },
                if (killed) "test" else null,
            )
        }
    val gateway =
        OrderGateway(
            broker,
            killSwitch,
            store.orders,
            store.ledgers,
            store.pendingFx,
            portfolios,
            limits,
            quotes,
            { OrderId("o-${++seq}") },
            clock,
        )
    val fills = FillProcessor(broker, store.orders, store.positions, store.ledgers, store.trades, quotes, clock, store.pendingFx)
    val fxSettler = FxSettler(store.pendingFx, quotes, store.ledgers, store.trades, clock)
    val calendar = TradingCalendar { _, date -> date.dayOfWeek.value in 1..5 }
    val cycle =
        RunTradingCycle(
            rules,
            broker,
            gateway,
            fills,
            killSwitch,
            quotes,
            judgmentSource,
            { watch.toList() },
            calendar,
            store.orders,
            store.positions,
            portfolios,
            store.status,
            clock,
            { entryGateReason },
            fxSettler,
            membership = { members },
            onCandidates = { candidateHints += it },
            limits = limits,
            opinionSource = { from, to ->
                if (opinionsBroken) error("view unreadable")
                opinions.filter { !it.decidedAt.isBefore(from) && !it.decidedAt.isAfter(to) }
            },
            moodSource = { asOf ->
                if (opinionsBroken) error("view unreadable")
                moods.filter { !it.decidedAt.isAfter(asOf) }
            },
            reboundScanner = if (backtestRebound) ReboundScanner(rules, quotes, calendar) else null,
            indexCloses = indexCloses,
            recentJudgments = recentJudgments,
            newsGateBlocks = newsGateBlocks,
            teamDecisions = { asOf ->
                teamDecisionReads++
                teamDecisions.filter { !it.decidedAt.isAfter(asOf) && asOf.isBefore(it.validUntil) }
            },
        )

    init {
        val days = generateSequence(LocalDate.of(2026, 11, 18)) { it.minusDays(1) }.take(20).toList().reversed()
        quotes.closes[SAMSUNG] = days.mapIndexed { i, d -> DailyClose(d, if (i == 19) bd("105") else bd("100")) }
    }

    fun judge(
        id: String = "j1",
        direction: JudgmentDirection = JudgmentDirection.POSITIVE,
        p: String = "0.9",
        at: Instant = clock.instant().minusSeconds(300),
        symbol: Symbol = SAMSUNG,
        model: String = "jev",
    ) {
        (judgmentSource as PointInTimeJudgments).all +=
            JudgmentInput(id, symbol, Market.KR, direction, bd(p), model, at, false, false, false, true)
    }

    fun price(
        p: String,
        symbol: Symbol = SAMSUNG,
    ) {
        quotes.prices[symbol] = bd(p)
    }

    fun enter(last: String = "106") {
        price(last)
        judge()
        cycle.run()
        cycle.run()
    }

    fun intent(
        side: Side = Side.BUY,
        kind: OrderKind = if (side == Side.BUY) OrderKind.ENTRY else OrderKind.EXIT,
        qty: Int = 5,
        limit: String = "10000",
        last: String = "10000",
        symbol: Symbol = SAMSUNG,
        book: PaperBook = PaperBook.RULES,
    ): OrderIntent {
        quotes.prices[symbol] = bd(last)
        return buildIntent(book, kind, symbol, side, qty, limit, last)
    }

    private fun buildIntent(
        book: PaperBook,
        kind: OrderKind,
        symbol: Symbol,
        side: Side,
        qty: Int,
        limit: String,
        last: String,
    ) = OrderIntent(
        book,
        "entry.judgment_sma",
        kind,
        symbol,
        Market.KR,
        side,
        qty,
        bd(limit),
        bd(last),
        bd(limit).multiply(BigDecimal(qty)),
        InputSnapshot(clock.instant(), mapOf("k" to "v"), listOf("j1")),
    )
}
