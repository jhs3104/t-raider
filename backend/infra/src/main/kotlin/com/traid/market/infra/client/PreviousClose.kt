package com.traid.market.infra.client

import com.traid.common.Market
import com.traid.common.zone
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.support.toss.TossCandle
import com.traid.support.toss.TossClient
import com.traid.support.toss.TossPrice
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/**
 * 휴장·장 시작 전에는 현재가가 직전 거래일 종가다. 그래서 오늘이 아니라 현재가의 날짜보다 앞선 일봉을 기준으로 삼는다.
 * candles는 최신 봉부터다.
 */
internal fun previousCloseBefore(
    candles: List<TossCandle>,
    priceDate: LocalDate,
    zone: ZoneId,
): BigDecimal? =
    candles
        .firstOrNull {
            it.timestamp
                .atZoneSameInstant(zone)
                .toLocalDate()
                .isBefore(priceDate)
        }?.close

internal const val KOSPI_INDICATOR = "KOSPI"
internal const val KOSDAQ_INDICATOR = "KOSDAQ"

internal class Change(
    val change: BigDecimal?,
    val rate: BigDecimal?,
)

internal fun changeFrom(
    value: BigDecimal,
    previousClose: BigDecimal?,
): Change = Change(previousClose?.let { value - it }, previousClose?.let { IndexQuote.rateOf(value, it) })

internal class PreviousCloseCache(
    private val clock: Clock = Clock.systemUTC(),
    private val failureTtl: Duration = Duration.ofMinutes(10),
) {
    private val values = ConcurrentHashMap<String, BigDecimal>()
    private val failures = ConcurrentHashMap<String, Instant>()

    fun get(
        symbol: String,
        priceDate: LocalDate,
        load: () -> BigDecimal?,
    ): BigDecimal? {
        val key = "$symbol|$priceDate"
        values[key]?.let { return it }
        val now = clock.instant()
        failures[key]?.let { if (Duration.between(it, now) < failureTtl) return null }
        val loaded =
            try {
                load()
            } catch (e: Exception) {
                failures[key] = now
                throw e
            }
        if (loaded == null) failures[key] = now else values[key] = loaded
        return loaded
    }
}

internal fun TossClient.indicatorPreviousClose(
    cache: PreviousCloseCache,
    symbol: String,
    price: TossPrice,
    fallbackDate: LocalDate,
    count: Int,
): BigDecimal? {
    val zone = Market.KR.zone()
    val priceDate = price.timestamp?.atZoneSameInstant(zone)?.toLocalDate() ?: fallbackDate
    return cache.get(symbol, priceDate) { previousCloseBefore(indicatorCandles(symbol, "1d", count).candles, priceDate, zone) }
}
