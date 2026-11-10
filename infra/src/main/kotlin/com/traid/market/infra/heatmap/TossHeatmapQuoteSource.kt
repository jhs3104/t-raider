package com.traid.market.infra.heatmap

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.market.infra.PreviousCloseCache
import com.traid.market.infra.TossSessionStatus
import com.traid.market.infra.previousCloseBefore
import com.traid.market.query.HeatmapQuoteSource
import com.traid.market.query.QuoteSnapshot
import com.traid.support.toss.TossClient
import com.traid.support.toss.TossPrice
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 토스 `GET /api/v1/prices`(한 번에 최대 200종목)로 현재가를 받고, 전일 종가는 일봉 캔들로 구해 등락률을 만든다.
 * 종목별 결과는 60초 캐시하고, 모자란 종목만 묶음(배치)으로 병렬로 받는다. 전일 종가는 날짜가 바뀌기 전까지 다시 받지 않는다.
 * 일봉은 초당 20건 한도가 있어 호출 간격을 둔다. 한 요청이 기다리는 시간은 timeout까지이고, 그때까지 못 받은 종목은 null로 두되
 * 받는 일은 계속되어 다음 요청에서 채워진다.
 * 키가 비어 있으면 요청을 보내지 않고 빈 등락률을 돌려준다.
 */
class TossHeatmapQuoteSource internal constructor(
    private val toss: TossClient,
    private val clock: Clock,
    private val session: TossSessionStatus,
    private val batchSize: Int = BATCH_SIZE,
    private val timeout: Duration = Duration.ofSeconds(12),
    private val ttl: Duration = Duration.ofSeconds(60),
    private val candleSpacing: Duration = Duration.ofMillis(60),
    parallelism: Int = 6,
) : HeatmapQuoteSource {
    constructor(toss: TossClient, clock: Clock) : this(toss, clock, TossSessionStatus(toss, clock))

    private val log = LoggerFactory.getLogger(TossHeatmapQuoteSource::class.java)
    private val pool: ExecutorService =
        Executors.newFixedThreadPool(parallelism) { r -> Thread(r, "heatmap-quote").apply { isDaemon = true } }
    private val rates = ConcurrentHashMap<Symbol, Pair<Instant, Double>>()
    private val previousCloses = PreviousCloseCache()
    private val candleGate = Any()
    private var nextCandleAt = 0L

    override fun quotes(
        market: Market,
        symbols: List<Symbol>,
    ): QuoteSnapshot {
        val now = clock.instant()
        val status = status(market)
        if (!toss.enabled) return QuoteSnapshot(emptyMap(), status, null)
        val missing = symbols.filter { s -> rates[s]?.let { Duration.between(it.first, now) >= ttl } != false }.distinct()
        if (missing.isNotEmpty()) load(market, missing)
        val result = symbols.mapNotNull { s -> rates[s]?.let { s to it.second } }.toMap()
        return QuoteSnapshot(result, status, now)
    }

    private fun load(
        market: Market,
        missing: List<Symbol>,
    ) {
        val deadline = System.nanoTime() + timeout.toNanos()
        val priceFutures = missing.chunked(batchSize).map { chunk -> pool.submit(Callable { chunk to safePrices(chunk) }) }
        val changeFutures = mutableListOf<Future<*>>()
        for (f in priceFutures) {
            val (chunk, prices) = awaitOrNull(f, deadline) ?: continue
            val bySymbol = prices.associateBy { it.symbol }
            for (symbol in chunk) {
                val price = bySymbol[symbol.value] ?: continue
                changeFutures += pool.submit { compute(market, symbol, price) }
            }
        }
        changeFutures.forEach { awaitOrNull(it, deadline) }
    }

    private fun compute(
        market: Market,
        symbol: Symbol,
        price: TossPrice,
    ) {
        try {
            val zone = market.zone()
            val priceDate = (price.timestamp?.atZoneSameInstant(zone) ?: clock.instant().atZone(zone)).toLocalDate()
            val previous =
                previousCloses.get(symbol.value, priceDate) {
                    throttleCandles()
                    previousCloseBefore(toss.candles(symbol, "1d", CANDLE_COUNT).candles, priceDate, zone)
                } ?: return
            if (previous.signum() == 0) return
            val rate =
                price.lastPrice
                    .subtract(previous)
                    .divide(previous, MATH)
                    .toDouble()
            rates[symbol] = clock.instant() to rate
        } catch (e: Exception) {
            log.debug("Heatmap change failed for {}: {}", symbol, e.javaClass.simpleName)
        }
    }

    private fun throttleCandles() {
        val wait =
            synchronized(candleGate) {
                val now = System.nanoTime()
                val at = maxOf(now, nextCandleAt)
                nextCandleAt = at + candleSpacing.toNanos()
                at - now
            }
        if (wait > 0) Thread.sleep(wait / NANOS_PER_MILLI, (wait % NANOS_PER_MILLI).toInt())
    }

    private fun safePrices(chunk: List<Symbol>): List<TossPrice> =
        try {
            toss.prices(chunk)
        } catch (e: Exception) {
            log.warn("Heatmap price batch failed: {}", e.javaClass.simpleName)
            emptyList()
        }

    private fun <T> awaitOrNull(
        f: Future<T>,
        deadline: Long,
    ): T? =
        try {
            f.get(maxOf(deadline - System.nanoTime(), 0L), TimeUnit.NANOSECONDS)
        } catch (e: Exception) {
            null
        }

    private fun status(market: Market): SessionStatus =
        if (toss.enabled) {
            if (market == Market.KR) session.kr() else session.us()
        } else {
            MarketSessions.status(market, clock.instant()) { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
        }

    private companion object {
        const val BATCH_SIZE = 200
        const val CANDLE_COUNT = 5
        const val NANOS_PER_MILLI = 1_000_000L
        val MATH = java.math.MathContext(10)
    }
}
