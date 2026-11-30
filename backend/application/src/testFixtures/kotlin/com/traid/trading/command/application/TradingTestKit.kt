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
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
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

    /** 시세를 물어본 종목. 후보와 보유 종목만 묻는지 본다. */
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

    /** 일봉 종가 조회가 실패하는 종목. */
    val closesFail = mutableSetOf<Symbol>()

    /** 종목별 일봉(시가·고가·저가·종가·거래량). 돌파 훑기와 지지선 손절 계획이 쓴다. */
    val candles = HashMap<Symbol, List<DailyCandle>>()

    /** 일봉을 물어본 종목(순서대로). 하루 한 번만 훑는지, 상한을 지키는지 본다. */
    val candleCalls = mutableListOf<Symbol>()

    /** 일봉을 줄 때마다 부른다(훑기가 청산·보호 주문보다 먼저 도는지 보려고 그 시점의 상태를 본다). */
    var onCandles: (Symbol) -> Unit = {}

    /** true면 [before]를 무시하고 진행 중인 봉까지 준다. 훑기가 스스로 버리는지 본다. */
    var leakFormingBar = false

    /** true면 일봉 조회가 실패한다. */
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

    /** 환율을 받은 시각. 기본은 시계의 지금이고, 낡은 환율을 흉내 내려면 바꾼다. */
    var fxAt: Instant? = null

    /** true면 환율 조회가 실패한다. */
    var fxFails = false

    override fun usdKrwQuote(): Quote {
        check(!fxFails) { "fx down" }
        return Quote(fx, fxAt ?: clock?.instant() ?: Instant.EPOCH)
    }
}

/** 시점 필터를 일부러 하지 않는 신호원. 미래 판정이 새어 들어와도 규칙이 막는지 본다. */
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
) : JudgmentSource {
    override fun judgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput> = all.filter { !it.decidedAt.isBefore(notBefore) && !it.decidedAt.isAfter(asOf) }

    override fun nasdaqChangePct(asOf: Instant): IndicatorReading? = null
}

enum class SpyMode { NORMAL, TIMEOUT_AFTER_DELIVERY, TIMEOUT_LOST, THROW, REJECT }

/** submit 호출을 세는 증권사 감시자. 실제 처리는 모의 증권사에 맡긴다. */
class SpyBroker(
    private val delegate: Broker,
) : Broker by delegate {
    val submits = mutableListOf<BrokerOrderRequest>()
    val cancels = mutableListOf<OrderId>()

    /** 호출 순서. `submit:종류:지정가`, `cancel:주문ID`. 보호 주문을 바꿀 때 새 주문이 먼저인지 본다. */
    val events = mutableListOf<String>()
    var mode = SpyMode.NORMAL

    /** true면 조회가 실패한다(Error). */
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

/** 엔진 전체를 메모리로 조립한 시험대. 2026-11-19(목) 10:00 KST에서 시작한다. */
class Rig(
    val rules: RuleSet = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.WATCHLIST),
    val limits: TradingLimits = TradingLimits(),
    start: Instant = Instant.parse("2026-11-19T01:00:00Z"),
    val judgmentSource: JudgmentSource = PointInTimeJudgments(),
    /** true면 백테스트처럼 반등 훑기(ADR-0024)를 순환에 붙인다. 운영 엔진의 조립은 붙이지 않는다(기본값). */
    backtestRebound: Boolean = false,
) {
    val clock = SteppingClock(start)
    val quotes = FakeQuotes().also { it.clock = clock }
    val store = InMemoryTradingStore()
    val paper = PaperBroker(quotes, rules.costs, clock)
    val broker = SpyBroker(paper)
    var killed = false

    /** killed가 true일 때 true면 신규 매수 중지(PAUSE_ENTRIES), false면 전체 정지(HALT). */
    var pauseOnly = false
    var killSwitchBroken = false
    val watch = mutableListOf(Instrument(SAMSUNG, Market.KR, "삼성전자"))

    /** 지수 구성 종목(`INDEX_MEMBERS` 범위). 시험이 바꾼다. */
    var members: IndexMembership = IndexMembership.EMPTY
    val candidateHints = mutableListOf<List<Instrument>>()

    /** 계약 뷰 `trading_opinion_v`, `trading_mood_v`의 자리(ADR-0021). 시점 기준으로 읽는다. 시험이 채운다. */
    val opinions = mutableListOf<com.traid.trading.command.domain.vo.OpinionInput>()
    val moods = mutableListOf<com.traid.trading.command.domain.vo.MoodInput>()
    var opinionsBroken = false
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
            EntryGate.OPEN,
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

    /** 진입 주문을 내고 체결시켜 보유 종목과 짝 보호 주문까지 만든다. */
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
    ): OrderIntent {
        quotes.prices[symbol] = bd(last)
        return buildIntent(kind, symbol, side, qty, limit, last)
    }

    private fun buildIntent(
        kind: OrderKind,
        symbol: Symbol,
        side: Side,
        qty: Int,
        limit: String,
        last: String,
    ) = OrderIntent(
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
