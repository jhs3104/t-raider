package com.traid.market.infra.client

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.market.query.HeatmapQuoteSource
import com.traid.market.query.QuoteSnapshot
import com.traid.support.toss.TossClient
import com.traid.support.toss.TossPrice
import com.traid.support.toss.TossRateLimitedException
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** 토스 `GET /api/v1/prices`는 한 번에 최대 200종목이다. 호출 한도는 TossClient가 지킨다(일봉 15/s, 시세 10/s). */
class TossHeatmapQuoteSource internal constructor(
    private val toss: TossClient,
    private val clock: Clock,
    private val session: TossSessionStatus,
    private val batchSize: Int = BATCH_SIZE,
    private val timeout: Duration = Duration.ofSeconds(12),
    private val ttl: Duration = Duration.ofSeconds(60),
    private val failureTtl: Duration = Duration.ofMinutes(10),
    parallelism: Int = 6,
    queueSize: Int = QUEUE_SIZE,
) : HeatmapQuoteSource {
    constructor(toss: TossClient, clock: Clock) : this(toss, clock, TossSessionStatus(toss, clock))

    private val log = LoggerFactory.getLogger(TossHeatmapQuoteSource::class.java)
    private val pool: ExecutorService =
        ThreadPoolExecutor(
            parallelism,
            parallelism,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(queueSize),
            { r -> Thread(r, "heatmap-quote").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy(),
        )
    private val rates = ConcurrentHashMap<Symbol, Pair<Instant, Double>>()
    private val failures = ConcurrentHashMap<Symbol, Instant>()
    private val inFlight = ConcurrentHashMap.newKeySet<Symbol>()
    private val previousCloses = PreviousCloseCache(clock, failureTtl)

    override fun quotes(
        market: Market,
        symbols: List<Symbol>,
    ): QuoteSnapshot {
        val now = clock.instant()
        val status = status(market)
        if (!toss.enabled) return QuoteSnapshot(emptyMap(), status, null)
        val wanted =
            symbols.distinct().filter { s ->
                val fresh = rates[s]?.let { Duration.between(it.first, now) < ttl } == true
                val failedRecently = failures[s]?.let { Duration.between(it, now) < failureTtl } == true
                !fresh && !failedRecently
            }
        val missing = wanted.filter { inFlight.add(it) }
        if (missing.isNotEmpty()) load(market, missing)
        val result = symbols.mapNotNull { s -> rates[s]?.let { s to it.second } }.toMap()
        return QuoteSnapshot(result, status, now)
    }

    private fun load(
        market: Market,
        missing: List<Symbol>,
    ) {
        val deadline = System.nanoTime() + timeout.toNanos()
        val batches =
            missing.chunked(batchSize).map { chunk ->
                submit(chunk) { fetchBatch(market, chunk) }.also { if (it == null) chunk.forEach { s -> inFlight.remove(s) } }
            }
        val changes = batches.flatMap { f -> f?.let { awaitOrNull(it, deadline) }.orEmpty() }
        changes.forEach { awaitOrNull(it, deadline) }
    }

    private fun fetchBatch(
        market: Market,
        chunk: List<Symbol>,
    ): List<Future<*>> {
        val bySymbol = safePrices(chunk).associateBy { it.symbol }
        return chunk.mapNotNull { symbol ->
            val price = bySymbol[symbol.value]
            if (price == null) {
                fail(symbol)
                null
            } else {
                submit(listOf(symbol)) { compute(market, symbol, price) }
            }
        }
    }

    private fun <T> submit(
        symbols: List<Symbol>,
        task: () -> T,
    ): Future<T>? =
        try {
            pool.submit(Callable { task() })
        } catch (e: RejectedExecutionException) {
            symbols.forEach { inFlight.remove(it) }
            null
        }

    private fun fail(symbol: Symbol) {
        failures[symbol] = clock.instant()
        inFlight.remove(symbol)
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
                    previousCloseBefore(toss.candles(symbol, "1d", CANDLE_COUNT).candles, priceDate, zone)
                }
            if (previous == null || previous.signum() == 0) {
                failures[symbol] = clock.instant()
                return
            }
            val rate =
                price.lastPrice
                    .subtract(previous)
                    .divide(previous, MATH)
                    .toDouble()
            rates[symbol] = clock.instant() to rate
        } catch (e: TossRateLimitedException) {
        } catch (e: Exception) {
            failures[symbol] = clock.instant()
            log.debug("Heatmap change failed for {}: {}", symbol, e.javaClass.simpleName)
        } finally {
            inFlight.remove(symbol)
        }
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
        const val QUEUE_SIZE = 1000
        val MATH = java.math.MathContext(10)
    }
}
