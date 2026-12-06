package com.traid.trading.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.support.toss.TossCalendar
import com.traid.support.toss.TossCandlePage
import com.traid.support.toss.TossClient
import com.traid.trading.command.application.BacktestBarSource
import com.traid.trading.command.application.DailyBar
import com.traid.trading.command.application.IndexBarSource
import com.traid.trading.command.application.IndexCloseSource
import com.traid.trading.command.application.Quote
import com.traid.trading.command.application.QuoteSource
import com.traid.trading.command.application.TradingCalendar
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.infra.adapter.RequestPacer
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/**
 * TossClient의 읽기 전용 GET만 쓴다. 토스 키가 없으면 시세는 null이고 엔진은 진입 주문을 내지 않는다.
 * [Quote.at]은 받은 시각이다. 실패하면 마지막 값을 그 시각 그대로 돌려줘서 낡은 값이 드러난다.
 */
class TossQuoteSource(
    private val toss: TossClient?,
    private val clock: Clock,
    private val trackedSymbols: () -> Collection<Symbol> = { emptyList() },
    private val fallbackFx: () -> Quote? = { null },
    private val priceTtl: Duration = Duration.ofSeconds(5),
    private val closesTtl: Duration = Duration.ofHours(1),
    private val fxTtl: Duration = Duration.ofSeconds(60),
) : QuoteSource {
    private val log = LoggerFactory.getLogger(TossQuoteSource::class.java)

    private data class Cached<T>(
        val value: T,
        val at: Instant,
    )

    private val prices = HashMap<Symbol, Cached<BigDecimal>>()
    private val closes = HashMap<Triple<Symbol, LocalDate, Int>, Cached<List<DailyClose>>>()
    private val candlesCache = HashMap<Triple<Symbol, LocalDate, Int>, Cached<List<DailyCandle>>>()
    private var fx: Cached<BigDecimal>? = null

    @Volatile var lastPriceFetchAt: Instant? = null
        private set

    @Volatile var lastError: String? = null
        private set

    val enabled: Boolean get() = toss?.enabled == true

    @Synchronized
    override fun lastPrice(
        symbol: Symbol,
        market: Market,
    ): Quote? {
        if (!enabled) return null
        val now = clock.instant()
        val hit = prices[symbol]
        if (hit != null && Duration.between(hit.at, now) < priceTtl) return Quote(hit.value, hit.at)
        refresh(symbol, now)
        return prices[symbol]?.let { Quote(it.value, it.at) }
    }

    private fun refresh(
        wanted: Symbol,
        now: Instant,
    ) {
        val symbols = (trackedSymbols() + wanted).distinct()
        try {
            for (chunk in symbols.chunked(MAX_SYMBOLS)) {
                for (p in toss!!.prices(chunk)) prices[Symbol(p.symbol)] = Cached(p.lastPrice, now)
            }
            lastPriceFetchAt = now
            lastError = null
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName
            log.warn("toss prices failed: {}", e.javaClass.simpleName)
        }
    }

    @Synchronized
    override fun dailyCloses(
        symbol: Symbol,
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyClose> {
        val client = toss?.takeIf { it.enabled } ?: return emptyList()
        val key = Triple(symbol, before, count)
        val now = clock.instant()
        closes[key]?.let { if (Duration.between(it.at, now) < closesTtl) return it.value }
        val zone = market.zone()
        val page = client.candles(symbol, "1d", minOf(count + EXTRA_CANDLES, MAX_CANDLES))
        val result =
            page.candles
                .map { DailyClose(it.timestamp.atZoneSameInstant(zone).toLocalDate(), it.close) }
                .filter { it.date.isBefore(before) }
                .distinctBy { it.date }
                .sortedBy { it.date }
                .takeLast(count)
        closes[key] = Cached(result, now)
        return result
    }

    @Synchronized
    override fun dailyCandles(
        symbol: Symbol,
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyCandle> {
        val client = toss?.takeIf { it.enabled } ?: return emptyList()
        val key = Triple(symbol, before, count)
        val now = clock.instant()
        candlesCache.values.removeIf { Duration.between(it.at, now) > EVICT_AFTER }
        closes.values.removeIf { Duration.between(it.at, now) > EVICT_AFTER }
        candlesCache[key]?.let { if (Duration.between(it.at, now) < closesTtl) return it.value }
        val zone = market.zone()
        val page = client.candles(symbol, "1d", minOf(count + EXTRA_CANDLES, MAX_CANDLES))
        val result =
            page.candles
                .map { DailyCandle(it.timestamp.atZoneSameInstant(zone).toLocalDate(), it.open, it.high, it.low, it.close, it.volume) }
                .filter { it.date.isBefore(before) }
                .distinctBy { it.date }
                .sortedBy { it.date }
                .takeLast(count)
        candlesCache[key] = Cached(result, now)
        return result
    }

    /** 낡은 값은 시각으로 드러나고, 신선도는 주문 게이트가 판단한다. */
    @Synchronized
    override fun usdKrwQuote(): Quote {
        val now = clock.instant()
        fx?.let { if (Duration.between(it.at, now) < fxTtl) return Quote(it.value, it.at) }
        if (enabled) {
            try {
                val rate = toss!!.exchangeRate().rate
                fx = Cached(rate, now)
                return Quote(rate, now)
            } catch (e: Exception) {
                log.warn("toss exchange rate failed: {}", e.javaClass.simpleName)
            }
        }
        fx?.let { return Quote(it.value, it.at) }
        return fallbackFx() ?: error("usd/krw exchange rate unavailable")
    }

    private companion object {
        const val MAX_SYMBOLS = 200
        const val EXTRA_CANDLES = 3
        const val MAX_CANDLES = 200
        val EVICT_AFTER: Duration = Duration.ofDays(1)
    }
}

class TossTradingCalendar(
    private val toss: TossClient?,
    clock: Clock,
) : TradingCalendar {
    private val kr =
        com.traid.support.cache
            .TimedValue<TossCalendar>(clock, CALENDAR_TTL)
    private val us =
        com.traid.support.cache
            .TimedValue<TossCalendar>(clock, CALENDAR_TTL)

    override fun isTradingDay(
        market: Market,
        date: LocalDate,
    ): Boolean {
        val client = toss?.takeIf { it.enabled }
        val calendar =
            client?.let { c ->
                runCatching { if (market == Market.KR) kr.get { c.krCalendar(null) } else us.get { c.usCalendar(null) } }.getOrNull()
            }
        val known = calendar?.let { listOf(it.today, it.previousBusinessDay, it.nextBusinessDay) }?.firstOrNull { it.date == date }
        return known?.tradingDay ?: (date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY)
    }

    private companion object {
        val CALENDAR_TTL: Duration = Duration.ofHours(1)
    }
}

/**
 * ADR-0020: 요청마다 pacer를 먼저 지난다. 토스 캔들은 한 번에 최대 200개이고 최신 봉부터 오며 `before`로 이어 받는다.
 * 요청한 시작일까지 [MAX_PAGES] 안에 닿지 못하면 실패한다. 받은 적 없는 기간을 본 것으로 기록하지 않기 위해서다.
 */
class TossBacktestBars internal constructor(
    private val pacer: RequestPacer,
    private val available: () -> Boolean,
    private val sleeper: (Duration) -> Unit = { wait -> Thread.sleep(wait.toMillis()) },
    private val clock: Clock = Clock.systemUTC(),
    private val fetch: (Symbol, java.time.OffsetDateTime?) -> TossCandlePage,
) : BacktestBarSource {
    constructor(toss: TossClient?, pacer: RequestPacer, clock: Clock = Clock.systemUTC()) :
        this(pacer, { toss?.enabled == true }, clock = clock, fetch = { symbol, before -> toss!!.candles(symbol, "1d", PAGE, before) })

    override fun bars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar> {
        check(available()) { "Toss credentials are not configured: no daily bars for a backtest" }
        val zone = market.zone()
        val bars = LinkedHashMap<LocalDate, DailyBar>()
        // 지난 기간은 끝날 다음 날 그 시장 자정 전 봉부터 받는다. 오늘까지면 최신 봉부터다.
        var before: java.time.OffsetDateTime? =
            if (to.isBefore(LocalDate.now(clock.withZone(zone)))) to.plusDays(1).atStartOfDay(zone).toOffsetDateTime() else null
        var reached = false
        for (page in 1..MAX_PAGES) {
            val result = fetchWaitingOutRateLimits(symbol, before)
            if (result.candles.isEmpty()) {
                reached = true
                break
            }
            for (c in result.candles) {
                val d = c.timestamp.atZoneSameInstant(zone).toLocalDate()
                if (!d.isBefore(from) && !d.isAfter(to)) bars[d] = DailyBar(d, c.open, c.close, c.high, c.low, c.volume)
            }
            val oldest =
                result.candles
                    .minOf { it.timestamp }
                    .atZoneSameInstant(zone)
                    .toLocalDate()
            before = result.nextBefore
            // 이어 받을 자리가 없으면 그 종목의 봉이 거기서 끝난 것으로 본다(상장이 늦은 종목).
            if (before == null || !oldest.isAfter(from)) {
                reached = true
                break
            }
        }
        check(reached) { "daily bars for ${symbol.value} do not reach back to $from within $MAX_PAGES requests of $PAGE" }
        return bars.values.sortedBy { it.date }
    }

    private fun fetchWaitingOutRateLimits(
        symbol: Symbol,
        before: java.time.OffsetDateTime?,
    ): TossCandlePage {
        var wait = Duration.ofSeconds(1)
        var strikes = 0
        while (true) {
            pacer.acquire()
            try {
                return fetch(symbol, before)
            } catch (e: Exception) {
                if (!isRateLimited(e) || ++strikes > MAX_RATE_LIMIT_WAITS) throw e
                log.warn(
                    "backtest candle request rate limited ({}); waiting {} ms (attempt {})",
                    e.javaClass.simpleName,
                    wait.toMillis(),
                    strikes,
                )
                sleeper(wait)
                wait = minOf(wait.multipliedBy(2), MAX_WAIT)
            }
        }
    }

    private fun isRateLimited(e: Exception): Boolean =
        e is com.traid.support.toss.TossRateLimitedException || e.message?.contains("status=429") == true

    private val log = LoggerFactory.getLogger(TossBacktestBars::class.java)

    companion object {
        val MAX_WAIT: Duration = Duration.ofSeconds(30)
        const val MAX_RATE_LIMIT_WAITS = 60
        const val PAGE = 200
        const val MAX_PAGES = 5
    }
}

/**
 * 시장 추세 관문(ADR-0033, 설계 4절)의 지수 일봉. 국내는 토스 지표 일봉 `KOSPI`(`/api/v1/market-indicators/{symbol}/candles`),
 * 미국은 토스에 지수가 없으므로 S&P500 ETF `SPY`의 종목 일봉이다(docs/reference/external-apis.md). 이어 받기와 호출 간격은 [TossBacktestBars]와 같다.
 */
class TossIndexBars internal constructor(
    private val kr: TossBacktestBars,
    private val us: TossBacktestBars,
) : IndexBarSource {
    constructor(toss: TossClient?, pacer: RequestPacer, clock: Clock = Clock.systemUTC()) :
        this(
            TossBacktestBars(
                pacer,
                { toss?.enabled == true },
                clock = clock,
                fetch = { _, before -> toss!!.indicatorCandles(KR_INDEX, "1d", TossBacktestBars.PAGE, before) },
            ),
            TossBacktestBars(toss, pacer, clock),
        )

    override fun bars(
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar> =
        when (market) {
            Market.KR -> kr.bars(Symbol(KR_INDEX), market, from, to)
            Market.US -> us.bars(Symbol(US_INDEX), market, from, to)
        }

    companion object {
        const val KR_INDEX = "KOSPI"
        const val US_INDEX = "SPY"
    }
}

/**
 * 모의 엔진의 시장 추세 관문(ADR-0035 2단계)이 읽는 지수 종가. 측정과 같은 지수, 같은 엔드포인트다([TossIndexBars]):
 * 국내 토스 지표 일봉 `KOSPI`, 미국 `SPY` 종목 일봉(docs/reference/external-apis.md). 한 번에 이동평균에 필요한 만큼만 받는다.
 * 토스 키가 없으면 비어 있고(관문이 닫힌다), 받지 못하면 예외를 던진다(순환이 실패로 남기고 관문이 닫힌다).
 * 마지막 완결 봉([before] 전날)까지 받은 답만 [ttl] 동안 기억한다. 공급자가 그 봉을 아직 내지 않았으면 다음 순환에서 다시 받는다.
 */
class TossIndexCloses(
    private val toss: TossClient?,
    private val clock: Clock,
    private val ttl: Duration = Duration.ofHours(1),
) : IndexCloseSource {
    private data class Cached(
        val closes: List<DailyClose>,
        val at: Instant,
    )

    private val cache = HashMap<Triple<Market, LocalDate, Int>, Cached>()

    @Synchronized
    override fun closes(
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyClose> {
        val client = toss?.takeIf { it.enabled } ?: return emptyList()
        val key = Triple(market, before, count)
        val now = clock.instant()
        cache.values.removeIf { Duration.between(it.at, now) >= ttl }
        cache[key]?.let { return it.closes }
        val wanted = minOf(count + EXTRA_CANDLES, TossBacktestBars.PAGE)
        val page =
            when (market) {
                Market.KR -> client.indicatorCandles(TossIndexBars.KR_INDEX, "1d", wanted)
                Market.US -> client.candles(Symbol(TossIndexBars.US_INDEX), "1d", wanted)
            }
        val zone = market.zone()
        val result =
            page.candles
                .map { DailyClose(it.timestamp.atZoneSameInstant(zone).toLocalDate(), it.close) }
                .filter { it.date.isBefore(before) }
                .distinctBy { it.date }
                .sortedBy { it.date }
                .takeLast(count)
        if (result.lastOrNull()?.date == before.minusDays(1)) cache[key] = Cached(result, now)
        return result
    }

    private companion object {
        const val EXTRA_CANDLES = 3
    }
}
