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
import com.traid.trading.command.domain.vo.PaperBook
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

/** 고가·저가·거래량을 주지 않으면 시가·종가로 채우고 거래량은 0이라 돌파 신호가 나지 않는다. */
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
    /** 판정이 끝난 시각(decidedAt)으로만 쓴다. */
    val judgments: List<JudgmentInput>,
    val nasdaqReadings: List<IndicatorReading> = emptyList(),
    val watchlist: Set<Symbol>,
    /** 오늘 기준 구성 종목이다. 과거 시점의 구성이 아니다. */
    val members: IndexMembership = IndexMembership.EMPTY,
    val usdKrw: BigDecimal = BigDecimal("1400"),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    /** 시장 추세 관문(설계 4절)이 켜졌을 때만 읽는다. 국내는 KOSPI, 미국은 SPY 일봉이다. 없는 시장은 관문이 닫힌다. */
    val indexSeries: Map<Market, List<DailyBar>> = emptyMap(),
)

data class RuleStat(
    val ruleId: String,
    val trades: Int,
    val wins: Int,
    val netPnlKrw: BigDecimal,
)

data class EquityPoint(
    val at: Instant,
    val pnlKrw: BigDecimal,
)

data class BacktestResult(
    val trades: List<ClosedTrade>,
    val netPnlKrw: BigDecimal,
    val maxDrawdownKrw: BigDecimal,
    val winRate: BigDecimal?,
    val tradeCount: Int,
    val byEntryRule: List<RuleStat>,
    val byExitRule: List<RuleStat>,
    val refusals: Map<String, Int>,
    val ordersSubmitted: Int,
    val openPositions: List<Position>,
    val equityCurve: List<EquityPoint>,
    val optimistic: Boolean = true,
)

data class BacktestRecord(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate?,
    val to: LocalDate?,
    val result: BacktestResult,
    val priceOnly: Boolean = false,
    val entryPaths: List<String> = emptyList(),
    val exitPolicy: com.traid.trading.command.domain.vo.ExitPolicy? = null,
    val exitByPath: Map<String, com.traid.trading.command.domain.vo.ExitPolicy> = emptyMap(),
    val chartFilter: Boolean = false,
)

interface BacktestResultStore {
    fun save(record: BacktestRecord)

    fun latest(): BacktestRecord?
}

class SteppingClock(
    var now: Instant,
    private val zone: ZoneId = ZoneId.of("UTC"),
) : Clock() {
    override fun getZone(): ZoneId = zone

    override fun withZone(zone: ZoneId): Clock = SteppingClock(now, zone)

    override fun instant(): Instant = now
}

/** 엔진의 [RunTradingCycle]을 일봉과 저장된 판정에 그대로 돌린다. 하루 두 번(시가, 종가 직전) 순환하고 일중 고저는 보지 않으므로 보호 주문도 이 두 가격으로만 발동한다. */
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
                // 과거를 되돌려 보므로 구성 종목은 각 틱에서 막 받은 것으로 본다. 최신성은 [BacktestRunner]가 실행 전에 확인했다.
                membership = { input.members.refreshedAt(clock.now) },
                limits = input.limits,
                breakoutScanner =
                    if (input.rules.breakout.enabled) {
                        BreakoutScanner(input.rules, quotes, calendar, Int.MAX_VALUE, Duration.ofDays(1))
                    } else {
                        null
                    },
                // 반등 경로(ADR-0024)는 백테스트에만 붙는다. 운영 엔진에는 없다.
                reboundScanner =
                    if (input.rules.rebound.enabled) {
                        ReboundScanner(input.rules, quotes, calendar, Int.MAX_VALUE, Duration.ofDays(1))
                    } else {
                        null
                    },
                // 운영 엔진과 같은 훑기를 쓰되, 백테스트는 한 순환에 그날 구성 종목을 모두 훑는다.
                pullbackScanner =
                    if (input.rules.pullback.enabled) {
                        PullbackScanner(input.rules, quotes, calendar, Int.MAX_VALUE, Duration.ofDays(1))
                    } else {
                        null
                    },
                indexCloses = if (input.rules.marketTrendGate.enabled) indexCloses(input.indexSeries) else null,
            )

        val equity = mutableListOf<EquityPoint>()
        for (tick in ticks(tradingDays).filter {
            (input.from == null || !it.date.isBefore(input.from)) &&
                (input.to == null || !it.date.isAfter(input.to))
        }) {
            clock.now = tick.at
            quotes.setTick(tick.market, tick.date, tick.phase)
            // 실제 엔진은 다음 순환에서 체결을 가져오므로, 진입 주문이 만료되지 않게 같은 시각에 세 번 돈다(주문·훑기, 훑은 신호로 주문, 체결 받고 보호 주문).
            cycle.run()
            cycle.run()
            cycle.run()
            if (tick.phase == Phase.CLOSE) equity += EquityPoint(tick.at, pnl(store, quotes, input.usdKrw))
        }
        return summarize(store, equity)
    }

    private fun indexCloses(series: Map<Market, List<DailyBar>>): IndexCloseSource {
        val sorted = series.mapValues { (_, bars) -> bars.sortedBy { it.date } }
        return IndexCloseSource { market, before, count ->
            sorted[market]
                .orEmpty()
                .filter { it.date.isBefore(before) }
                .takeLast(count)
                .map { DailyClose(it.date, it.close) }
        }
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
                        Tick(close.toInstant().minus(Duration.ofMinutes(1)), market, date, Phase.CLOSE),
                    )
                }
            }.sortedWith(compareBy<Tick> { it.at }.thenBy { it.market })

    private fun pnl(
        store: InMemoryTradingStore,
        quotes: TickQuotes,
        usdKrw: BigDecimal,
    ): BigDecimal {
        val realized = store.trades.findAll(PaperBook.RULES).fold(BigDecimal.ZERO) { a, t -> a.add(t.netPnlKrw) }
        val unrealized =
            store.positions.findAll(PaperBook.RULES).fold(BigDecimal.ZERO) { a, p ->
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
        val trades = store.trades.findAll(PaperBook.RULES)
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
            openPositions = store.positions.findAll(PaperBook.RULES),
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
