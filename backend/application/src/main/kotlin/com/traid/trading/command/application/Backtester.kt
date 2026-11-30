package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.ClosedTrade
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingLimits
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 백테스트용 일봉. 고가·저가·거래량은 지지·저항선이 필요한 규칙(ADR-0020)만 쓴다. 값을 주지 않으면 시가와 종가로 채우고 거래량은 0이다
 * (그런 봉으로는 돌파 신호가 나지 않는다).
 */
data class DailyBar(
    val date: LocalDate,
    val open: BigDecimal,
    val close: BigDecimal,
    val high: BigDecimal = open.max(close),
    val low: BigDecimal = open.min(close),
    val volume: BigDecimal = BigDecimal.ZERO,
)

data class BacktestSeries(
    val symbol: Symbol,
    val market: Market,
    val bars: List<DailyBar>,
)

data class BacktestInput(
    val rules: RuleSet,
    val limits: TradingLimits,
    val series: List<BacktestSeries>,
    /** 저장된 판정. 판정이 끝난 시각(decidedAt)으로만 쓰인다. */
    val judgments: List<JudgmentInput>,
    val nasdaqReadings: List<IndicatorReading> = emptyList(),
    /** 관심 종목 범위일 때의 매매 대상. */
    val watchlist: Set<Symbol>,
    /** 지수 구성 종목 범위일 때의 구성 종목. 시점을 되돌리지 않고 오늘 기준이다(과거 시점의 구성이 아니다). */
    val members: IndexMembership = IndexMembership.EMPTY,
    val usdKrw: BigDecimal = BigDecimal("1400"),
    /** 있으면 이 기간의 시각만 돈다. 앞쪽 일봉은 이동평균 계산용으로 쓴다. */
    val from: LocalDate? = null,
    val to: LocalDate? = null,
)

data class RuleStat(
    val ruleId: String,
    val trades: Int,
    val wins: Int,
    val netPnlKrw: BigDecimal,
)

data class EquityPoint(
    val at: Instant,
    /** 확정 순손익 + 보유 종목 평가손익(원). */
    val pnlKrw: BigDecimal,
)

data class BacktestResult(
    val trades: List<ClosedTrade>,
    /** 비용을 뺀 확정 순손익(원). */
    val netPnlKrw: BigDecimal,
    val maxDrawdownKrw: BigDecimal,
    /** 거래가 없으면 null. 비율(0.5 = 50%). */
    val winRate: BigDecimal?,
    val tradeCount: Int,
    val byEntryRule: List<RuleStat>,
    val byExitRule: List<RuleStat>,
    /** 거절 사유별 건수. */
    val refusals: Map<String, Int>,
    val ordersSubmitted: Int,
    val openPositions: List<Position>,
    val equityCurve: List<EquityPoint>,
    /** 모의 체결은 실제보다 낙관적이다. 항상 true. */
    val optimistic: Boolean = true,
)

data class BacktestRecord(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate?,
    val to: LocalDate?,
    val result: BacktestResult,
    /** 가격만 쓴 백테스트인가(판정 조건 없음). */
    val priceOnly: Boolean = false,
    /** 이 실행에서 켠 진입 경로의 규칙 ID. 옛 기록은 비어 있다. */
    val entryPaths: List<String> = emptyList(),
    /** 이 실행의 청산 방식. 켠 경로가 모두 같으면 그 값, 경로마다 다르면 null, 옛 기록도 null이다. */
    val exitPolicy: com.traid.trading.command.domain.vo.ExitPolicy? = null,
    /** 켠 경로마다 새로 연 보유 종목이 따른 청산 정책(규칙 ID -> 정책). 경로마다 다르면 [exitPolicy]는 null이다. 옛 기록은 비어 있다. */
    val exitByPath: Map<String, com.traid.trading.command.domain.vo.ExitPolicy> = emptyMap(),
    /** 이 실행에서 판정 경로에 차트 거름망(ADR-0024)을 걸었는가. 옛 기록은 false다. */
    val chartFilter: Boolean = false,
)

interface BacktestResultStore {
    fun save(record: BacktestRecord)

    fun latest(): BacktestRecord?
}

/** 테스트와 백테스트가 시각을 직접 움직이는 시계. */
class SteppingClock(
    var now: Instant,
    private val zone: ZoneId = ZoneId.of("UTC"),
) : Clock() {
    override fun getZone(): ZoneId = zone

    override fun withZone(zone: ZoneId): Clock = SteppingClock(now, zone)

    override fun instant(): Instant = now
}

/**
 * 같은 규칙 평가·한도·주문 게이트 코드를 일봉과 저장된 판정에 돌린다 (엔진의 [RunTradingCycle]을 그대로 쓴다).
 * 하루에 두 번(시가, 종가 직전) 순환한다. 일중 고저는 보지 않으므로 보호 주문 발동도 이 두 시점 가격으로만 본다.
 * 입력이 같으면 결과도 같다.
 */
class Backtester {
    fun run(input: BacktestInput): BacktestResult {
        val clock = SteppingClock(Instant.EPOCH)
        val store = InMemoryTradingStore()
        val tradingDays: Map<Market, Set<LocalDate>> =
            input.series.groupBy { it.market }.mapValues { (_, list) -> list.flatMap { s -> s.bars.map { it.date } }.toSet() }
        val calendar = TradingCalendar { market, date -> date in (tradingDays[market] ?: emptySet()) }
        val quotes = TickQuotes(input, clock)
        val broker =
            PaperBroker(quotes, input.rules.costs, clock) { market, at ->
                MarketSessions.status(market, at) { calendar.isTradingDay(market, it) } == com.traid.common.SessionStatus.OPEN
            }
        val inputs = StoredInputs(input.judgments, input.nasdaqReadings)
        var seq = 0
        val portfolios = PortfolioAssembler(store.positions, store.orders)
        val gateway =
            OrderGateway(
                broker,
                { KillSwitchState(false) },
                store.orders,
                store.ledgers,
                store.pendingFx,
                portfolios,
                input.limits,
                quotes,
                { OrderId("bt-${++seq}") },
                clock,
            )
        val fillProcessor =
            FillProcessor(broker, store.orders, store.positions, store.ledgers, store.trades, quotes, clock, store.pendingFx)
        val watch = input.series.filter { it.symbol in input.watchlist }.map { Instrument(it.symbol, it.market, it.symbol.value) }
        val cycle =
            RunTradingCycle(
                input.rules,
                broker,
                gateway,
                fillProcessor,
                { KillSwitchState(false) },
                quotes,
                inputs,
                { watch },
                calendar,
                store.orders,
                store.positions,
                portfolios,
                store.status,
                clock,
                EntryGate.OPEN,
                FxSettler(store.pendingFx, quotes, store.ledgers, store.trades, clock),
                // 과거 시점을 되돌려 보므로 구성 종목은 각 틱에서 막 받은 것으로 본다(최신성은 실행 전에 [BacktestRunner]가 오늘 기준으로 이미 확인했다).
                membership = { input.members.refreshedAt(clock.now) },
                limits = input.limits,
                // 되돌려 보는 훑기는 한꺼번에 끝낸다(운영에서는 순환마다 나눠서 한다). 입력이 같으면 결과도 같다.
                breakoutScanner =
                    if (input.rules.breakout.enabled) {
                        BreakoutScanner(input.rules, quotes, calendar, Int.MAX_VALUE, Duration.ofDays(1))
                    } else {
                        null
                    },
                // 반등 경로(ADR-0024)는 여기서만 순환에 붙는다. 운영 엔진의 조립에는 없다.
                reboundScanner =
                    if (input.rules.rebound.enabled) {
                        ReboundScanner(input.rules, quotes, calendar, Int.MAX_VALUE, Duration.ofDays(1))
                    } else {
                        null
                    },
            )

        val equity = mutableListOf<EquityPoint>()
        for (tick in ticks(tradingDays).filter {
            (input.from == null || !it.date.isBefore(input.from)) &&
                (input.to == null || !it.date.isAfter(input.to))
        }) {
            clock.now = tick.at
            quotes.setTick(tick.market, tick.date, tick.phase)
            // 실제 엔진은 10초 뒤 다음 순환에서 체결을 가져온다. 틱 사이가 길어서 진입 주문이 만료되지 않도록 같은 시각에 더 돈다:
            // 첫 순환은 주문을 내고 돌파 신호를 훑고, 둘째는 훑은 신호로 주문을 내고, 셋째는 그 주문의 체결을 가져와 보호 주문을 건다.
            cycle.run()
            cycle.run()
            cycle.run()
            if (tick.phase == Phase.CLOSE) equity += EquityPoint(tick.at, pnl(store, quotes, input.usdKrw))
        }
        return summarize(store, equity)
    }

    private enum class Phase { OPEN, CLOSE }

    private data class Tick(
        val at: Instant,
        val market: Market,
        val date: LocalDate,
        val phase: Phase,
    )

    private fun ticks(days: Map<Market, Set<LocalDate>>): List<Tick> =
        days
            .flatMap { (market, dates) ->
                dates.flatMap { date ->
                    val (open, close) = MarketSessions.regularSession(market, date)
                    listOf(
                        Tick(open.toInstant(), market, date, Phase.OPEN),
                        // 마감 1분 전. 이때까지는 장이 열려 있다.
                        Tick(close.toInstant().minus(Duration.ofMinutes(1)), market, date, Phase.CLOSE),
                    )
                }
            }.sortedWith(compareBy<Tick> { it.at }.thenBy { it.market })

    private fun pnl(
        store: InMemoryTradingStore,
        quotes: TickQuotes,
        usdKrw: BigDecimal,
    ): BigDecimal {
        val realized = store.trades.findAll().fold(BigDecimal.ZERO) { a, t -> a.add(t.netPnlKrw) }
        val unrealized =
            store.positions.findAll().fold(BigDecimal.ZERO) { a, p ->
                val last = quotes.lastKnown(p.symbol) ?: p.avgCost
                val fx = if (p.market == Market.US) usdKrw else BigDecimal.ONE
                a.add(last.subtract(p.avgCost).multiply(BigDecimal(p.quantity)).multiply(fx))
            }
        return realized.add(unrealized)
    }

    private fun summarize(
        store: InMemoryTradingStore,
        equity: List<EquityPoint>,
    ): BacktestResult {
        val trades = store.trades.findAll()
        var peak = BigDecimal.ZERO
        var maxDd = BigDecimal.ZERO
        for (p in equity) {
            if (p.pnlKrw > peak) peak = p.pnlKrw
            val dd = peak.subtract(p.pnlKrw)
            if (dd > maxDd) maxDd = dd
        }
        val wins = trades.count { it.netPnlKrw.signum() > 0 }
        val refusals =
            store.orders
                .all()
                .filter { it.status == OrderStatus.REJECTED && it.fill == null }
                .groupingBy { it.reason?.substringBefore(':') ?: "UNKNOWN" }
                .eachCount()
                .toSortedMap()
        return BacktestResult(
            trades = trades,
            netPnlKrw = trades.fold(BigDecimal.ZERO) { a, t -> a.add(t.netPnlKrw) },
            maxDrawdownKrw = maxDd,
            winRate =
                if (trades.isEmpty()) {
                    null
                } else {
                    BigDecimal(
                        wins,
                    ).divide(BigDecimal(trades.size), MathContext.DECIMAL64).setScale(4, RoundingMode.HALF_UP)
                },
            tradeCount = trades.size,
            byEntryRule = stats(trades) { it.entryRuleId },
            byExitRule = stats(trades) { it.exitRuleId },
            refusals = refusals,
            ordersSubmitted = store.ledgers.all().sumOf { it.ordersSubmitted },
            openPositions = store.positions.findAll(),
            equityCurve = equity,
        )
    }

    private fun stats(
        trades: List<ClosedTrade>,
        key: (ClosedTrade) -> String,
    ): List<RuleStat> =
        trades
            .groupBy(key)
            .toSortedMap()
            .map { (id, list) ->
                RuleStat(id, list.size, list.count { it.netPnlKrw.signum() > 0 }, list.fold(BigDecimal.ZERO) { a, t -> a.add(t.netPnlKrw) })
            }

    /** 지금 틱의 시가 또는 종가를 마지막 가격으로 내놓는다. 그날 봉이 없는 종목은 시세가 없다. */
    private class TickQuotes(
        private val input: BacktestInput,
        private val clock: Clock,
    ) : QuoteSource {
        private val current = HashMap<Symbol, BigDecimal>()
        private val known = HashMap<Symbol, BigDecimal>()

        fun setTick(
            market: Market,
            date: LocalDate,
            phase: Phase,
        ) {
            for (s in input.series.filter { it.market == market }) {
                val bar = s.bars.firstOrNull { it.date == date }
                if (bar == null) {
                    current.remove(s.symbol)
                } else {
                    val price = if (phase == Phase.OPEN) bar.open else bar.close
                    current[s.symbol] = price
                    known[s.symbol] = price
                }
            }
        }

        fun lastKnown(symbol: Symbol): BigDecimal? = known[symbol]

        override fun lastPrice(
            symbol: Symbol,
            market: Market,
        ): Quote? = current[symbol]?.let { Quote(it, clock.instant()) }

        override fun dailyCloses(
            symbol: Symbol,
            market: Market,
            before: LocalDate,
            count: Int,
        ): List<DailyClose> =
            input.series
                .filter { it.symbol == symbol && it.market == market }
                .flatMap { it.bars }
                .filter { it.date.isBefore(before) }
                .sortedBy { it.date }
                .takeLast(count)
                .map { DailyClose(it.date, it.close) }

        override fun dailyCandles(
            symbol: Symbol,
            market: Market,
            before: LocalDate,
            count: Int,
        ): List<DailyCandle> =
            input.series
                .filter { it.symbol == symbol && it.market == market }
                .flatMap { it.bars }
                .filter { it.date.isBefore(before) }
                .sortedBy { it.date }
                .takeLast(count)
                .map { DailyCandle(it.date, it.open, it.high, it.low, it.close, it.volume) }

        override fun usdKrwQuote(): Quote = Quote(input.usdKrw, clock.instant())
    }

    /** 저장된 판정. 일부러 시점 필터를 걸어서, 규칙 쪽의 시점 검사가 따로 막는지 시험할 수 있다. */
    private class StoredInputs(
        private val judgments: List<JudgmentInput>,
        private val nasdaq: List<IndicatorReading>,
    ) : JudgmentSource {
        override fun judgments(
            notBefore: Instant,
            asOf: Instant,
        ): List<JudgmentInput> = judgments.filter { !it.decidedAt.isBefore(notBefore) && !it.decidedAt.isAfter(asOf) }

        override fun nasdaqChangePct(asOf: Instant): IndicatorReading? =
            nasdaq.filter { !it.observedAt.isAfter(asOf) }.maxByOrNull { it.observedAt }
    }
}
