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
 * 현재가가 속한 날짜(zone 기준)보다 앞선 가장 최근 일봉의 종가. candles는 최신 봉부터다.
 * 휴장·장 시작 전에는 현재가가 직전 거래일 종가이므로, "오늘"이 아니라 현재가의 날짜를 기준으로 삼아야 등락이 0이 되지 않는다.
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

/** 토스 market-indicators에서 코스피를 가리키는 심볼. */
internal const val KOSPI_INDICATOR = "KOSPI"
internal const val KOSDAQ_INDICATOR = "KOSDAQ"

/** 현재가와 전일 종가로 만든 등락. 전일 종가가 없으면 둘 다 null. */
internal class Change(
    val change: BigDecimal?,
    val rate: BigDecimal?,
)

internal fun changeFrom(
    value: BigDecimal,
    previousClose: BigDecimal?,
): Change = Change(previousClose?.let { value - it }, previousClose?.let { IndexQuote.rateOf(value, it) })

/**
 * 심볼과 현재가 날짜별 전일 종가. 일봉은 하루에 한 번만 바뀌므로 같은 날짜의 값은 다시 받지 않는다.
 * 값을 못 구했으면(null) 저장하지 않아 다음에 다시 시도한다.
 */
internal class PreviousCloseCache(
    private val clock: Clock = Clock.systemUTC(),
    private val failureTtl: Duration = Duration.ofMinutes(10),
) {
    private val values = ConcurrentHashMap<String, BigDecimal>()
    private val failures = ConcurrentHashMap<String, Instant>()

    /**
     * 못 구했거나(null) 호출이 실패한 키는 failureTtl 동안 다시 부르지 않고 null을 돌려준다.
     * 실패 예외는 처음 한 번만 호출자에게 던진다.
     */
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

/** 한국 지표(코스피·코스닥)의 전일 종가. 기준은 현재가가 속한 날짜(KST)다. */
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
