package com.traid.trading.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.support.toss.TossCalendar
import com.traid.support.toss.TossCandlePage
import com.traid.support.toss.TossClient
import com.traid.trading.command.application.BacktestBarSource
import com.traid.trading.command.application.DailyBar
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
 * 토스 시세. 기존 [TossClient]의 읽기 전용 GET만 쓴다(`prices`, `candles`, `exchangeRate`).
 * - 현재가: 한 번에 묶어서(최대 200개) 받고 [priceTtl] 동안 둔다. 호출은 [trackedSymbols]의 종목을 함께 받아서 종목마다 따로 부르지 않는다.
 *   [Quote.at]은 우리가 값을 받은 시각이다(거래 시각이 아니다). 받는 데 실패하면 마지막으로 받은 값을 그 시각 그대로 돌려줘서 낡은 값은 낡았다고 드러난다.
 * - 일봉 종가: 종목·기준일마다 [closesTtl] 동안 둔다.
 * - 환율: [fxTtl] 동안 둔다. 못 받으면 마지막 값, 그것도 없으면 [fallbackFx](지표 이력의 원/달러), 그것도 없으면 예외다.
 * 토스 키가 없으면([enabled]가 false) 아무것도 부르지 않고 시세는 null이다. 엔진은 진입 주문을 내지 않는다.
 */
class TossQuoteSource(
    private val toss: TossClient?,
    private val clock: Clock,
    private val trackedSymbols: () -> Collection<Symbol> = { emptyList() },
    /** 환율을 못 받을 때 쓰는 마지막 기록(지표 이력의 원/달러). 시각을 그대로 담아서 낡았는지 드러난다. */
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
        val page = client.candles(symbol, "1d", count + EXTRA_CANDLES)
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

    /**
     * [before] 이전에 끝난 일봉(시가·고가·저가·종가·거래량). 종목·기준일마다 [closesTtl] 동안 둔다.
     * 호출은 토스 클라이언트의 호출 제한을 그대로 지킨다(돌파 훑기가 하루 한 번만 부르고 그 상한은 규칙 파일이 정한다).
     * 키가 없으면 빈 목록이다.
     */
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
        // 오래된 기준일의 항목은 다시 쓰이지 않는다: 하루 넘게 묵은 것은 버린다(캐시가 계속 자라지 않게).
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

    /**
     * 환율과 그 값을 받은 시각. 새로 받으면 지금 시각이고, 받지 못하면 마지막으로 받은 값을 그 시각 그대로 돌려준다.
     * 그것도 없으면 [fallbackFx](기록의 시각 포함), 그것도 없으면 예외다. 낡은 값은 시각으로 드러나고, 주문 게이트가 신선도를 판단한다.
     */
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

/**
 * 거래일 판단. 토스 시장 캘린더(오늘, 직전·다음 영업일)를 1시간 캐시하고, 모르는 날짜나 호출 실패는 평일이면 거래일로 본다.
 * 키가 없으면 호출하지 않는다.
 */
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
 * 백테스트용 일봉 공급. 일봉은 따로 저장하지 않고 토스에서 받는다. 한 번에 최대 200개라서 필요하면 거슬러 올라가며 이어 받는다.
 * 요청마다 [pacer]를 먼저 지난다. 이것은 토스 클라이언트의 공유 문(약 15/s) 위에 얹는 백테스트 전용 속도다(ADR-0020).
 */
class TossBacktestBars internal constructor(
    private val pacer: RequestPacer,
    private val available: () -> Boolean,
    private val sleeper: (Duration) -> Unit = { wait -> Thread.sleep(wait.toMillis()) },
    private val fetch: (Symbol, java.time.OffsetDateTime?) -> TossCandlePage,
) : BacktestBarSource {
    constructor(toss: TossClient?, pacer: RequestPacer) :
        this(pacer, { toss?.enabled == true }, fetch = { symbol, before -> toss!!.candles(symbol, "1d", PAGE, before) })

    override fun bars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar> {
        check(available()) { "Toss credentials are not configured: no daily bars for a backtest" }
        val zone = market.zone()
        val bars = LinkedHashMap<LocalDate, DailyBar>()
        var before: java.time.OffsetDateTime? = null
        for (page in 1..MAX_PAGES) {
            val result = fetchWaitingOutRateLimits(symbol, before)
            if (result.candles.isEmpty()) break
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
            if (before == null || oldest.isBefore(from)) break
        }
        return bars.values.sortedBy { it.date }
    }

    /**
     * 429(또는 공유 문이 쉬는 중이라 요청 없이 실패한 호출)를 받으면 실행을 중단하지 않고 기다렸다가 같은 쪽을 다시 받는다.
     * 기다리는 시간은 1초에서 시작해 두 배씩 늘고 [MAX_WAIT]를 넘지 않는다. 전체는 백테스트 제한 시간(5분)이 끊는다(인터럽트가 잠자기를 깬다).
     * 요청마다 [pacer]를 다시 지나므로 다시 받을 때도 백테스트 속도를 지킨다. 이 프로세스의 문만 쓰므로 engine에 부담을 더하지 않는다.
     */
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
