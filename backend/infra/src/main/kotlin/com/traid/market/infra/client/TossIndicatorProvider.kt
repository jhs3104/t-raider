package com.traid.market.infra.client

import com.traid.common.Market
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.Granularity
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.market.command.domain.vo.SeriesPoint
import com.traid.support.cache.TimedValue
import com.traid.support.toss.TossCandle
import com.traid.support.toss.TossClient
import com.traid.support.toss.TossPrice
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 토스에서 받는 글로벌 지표: 대신 쓰는 미국 ETF 5종과 한국 ETF(EWY), 코스피·코스닥, 한국 국채 3·10년, 원/달러.
 * 등락의 기준은 현재가가 속한 날짜보다 앞선 마지막 일봉 종가다(휴장·시간외에도 0이 되지 않게).
 * 현재가는 지표마다 부르지 않고 묶어서 한 번에 받는다.
 */
@Component
@Profile("!fake")
class TossIndicatorProvider(
    private val toss: TossClient,
    private val clock: Clock,
) : GlobalIndicatorProvider {
    private val etfPrices = TimedValue<Map<String, TossPrice>>(clock, PRICE_TTL)
    private val indicatorPrices = TimedValue<Map<String, TossPrice>>(clock, PRICE_TTL)
    private val sessions = TossSessionStatus(toss, clock)
    private val previousCloses = PreviousCloseCache(clock)
    private val usdKrw = TimedValue<GlobalIndicatorSnapshot>(clock, USD_KRW_TTL)

    override fun supports(id: GlobalIndicatorId) = id in ETFS || id in INDICATORS || id == GlobalIndicatorId.USD_KRW

    override fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
        if (!toss.enabled) return GlobalIndicatorSnapshot.unconfigured(id)
        return when (id) {
            in ETFS -> etf(id, ETFS.getValue(id))
            GlobalIndicatorId.KOSPI, GlobalIndicatorId.KOSDAQ -> koreanIndex(id, INDICATORS.getValue(id))
            GlobalIndicatorId.KR_BOND_3Y, GlobalIndicatorId.KR_BOND_10Y -> krBond(id, INDICATORS.getValue(id))
            GlobalIndicatorId.USD_KRW -> usdKrw.get { usdKrwSnapshot() }
            else -> error("토스가 담당하지 않는 지표: $id")
        }
    }

    private fun etf(
        id: GlobalIndicatorId,
        symbol: String,
    ): GlobalIndicatorSnapshot {
        val prices = etfPrices.get { toss.prices(ETFS.values.map(::Symbol)).associateBy { it.symbol } }
        val price = prices[symbol] ?: error("$symbol 현재가 없음")
        val zone = Market.US.zone()
        val priceDate = priceDate(price, zone)
        val previousClose =
            previousCloses.get(
                symbol,
                priceDate,
            ) { previousCloseBefore(toss.candles(Symbol(symbol), "1d", DAILY_LOOKBACK).candles, priceDate, zone) }
        val series = seriesOrEmpty { toss.candles(Symbol(symbol), "1m", SERIES_SIZE).candles }
        return intraday(id, price, previousClose, series, sessions.us())
    }

    private fun koreanIndex(
        id: GlobalIndicatorId,
        symbol: String,
    ): GlobalIndicatorSnapshot {
        val price = indicatorPrice(symbol)
        val previousClose =
            toss.indicatorPreviousClose(
                previousCloses,
                symbol,
                price,
                clock.instant().atZone(Market.KR.zone()).toLocalDate(),
                DAILY_LOOKBACK,
            )
        val series = seriesOrEmpty { toss.indicatorCandles(symbol, "1m", SERIES_SIZE).candles }
        return intraday(id, price, previousClose, series, sessions.kr())
    }

    private fun krBond(
        id: GlobalIndicatorId,
        symbol: String,
    ): GlobalIndicatorSnapshot {
        val price = indicatorPrice(symbol)
        val zone = Market.KR.zone()
        val daily = toss.indicatorCandles(symbol, "1d", BOND_SERIES_SIZE).candles
        val previousClose = previousCloseBefore(daily, priceDate(price, zone), zone)
        return GlobalIndicatorSnapshot(
            id = id,
            value = price.lastPrice,
            // 금리는 %p 차이만 보이고 등락률은 없다.
            change = changeFrom(price.lastPrice, previousClose).change,
            changeRate = null,
            asOf = price.timestamp?.toInstant() ?: clock.instant(),
            granularity = Granularity.DAILY,
            series = toSeries(daily),
            source = SOURCE,
            configured = true,
            status = sessions.kr(),
        )
    }

    private fun intraday(
        id: GlobalIndicatorId,
        price: TossPrice,
        previousClose: BigDecimal?,
        series: List<SeriesPoint>,
        status: SessionStatus,
    ): GlobalIndicatorSnapshot {
        val change = changeFrom(price.lastPrice, previousClose)
        return GlobalIndicatorSnapshot(
            id = id,
            value = price.lastPrice,
            change = change.change,
            changeRate = change.rate,
            asOf = price.timestamp?.toInstant() ?: clock.instant(),
            granularity = Granularity.INTRADAY,
            series = series,
            source = SOURCE,
            configured = true,
            status = status,
        )
    }

    private fun indicatorPrice(symbol: String): TossPrice =
        indicatorPrices.get { toss.indicatorPrices(INDICATORS.values.toList()).associateBy { it.symbol } }[symbol]
            ?: error("$symbol 현재가 없음")

    private fun priceDate(
        price: TossPrice,
        zone: ZoneId,
    ): LocalDate = (price.timestamp?.toInstant() ?: clock.instant()).atZone(zone).toLocalDate()

    private fun seriesOrEmpty(load: () -> List<TossCandle>): List<SeriesPoint> =
        try {
            toSeries(load())
        } catch (e: Exception) {
            emptyList()
        }

    private fun toSeries(candles: List<TossCandle>) =
        candles.sortedBy { it.timestamp.toInstant() }.map { SeriesPoint(it.timestamp.toInstant(), it.close) }

    /** 값은 midRate. 24시간 전 값과 비교하고, 추세선은 24시간을 4시간 간격 7점으로 잇는다. */
    private fun usdKrwSnapshot(): GlobalIndicatorSnapshot {
        val now = clock.instant()
        val current = toss.exchangeRate()
        val value = current.midRate ?: current.rate
        val past =
            (HOURS_BACK downTo STEP_HOURS step STEP_HOURS).mapNotNull { h ->
                val at = now.minus(Duration.ofHours(h.toLong()))
                rateAt(at)?.let { SeriesPoint(at, it) }
            }
        val dayAgo = past.firstOrNull { it.time == now.minus(Duration.ofHours(HOURS_BACK.toLong())) }?.value
        return GlobalIndicatorSnapshot(
            id = GlobalIndicatorId.USD_KRW,
            value = value,
            change = dayAgo?.let { value - it },
            changeRate = dayAgo?.let { IndexQuote.rateOf(value, it) },
            asOf = current.validFrom?.toInstant() ?: now,
            granularity = Granularity.INTRADAY,
            series = past + SeriesPoint(now, value),
            source = SOURCE,
            configured = true,
        )
    }

    private fun rateAt(at: Instant): BigDecimal? =
        try {
            toss.exchangeRate(at.atOffset(ZoneOffset.UTC)).let { it.midRate ?: it.rate }
        } catch (e: Exception) {
            null
        }

    private companion object {
        const val SOURCE = "토스증권"
        const val DAILY_LOOKBACK = 5
        const val SERIES_SIZE = 120
        const val BOND_SERIES_SIZE = 30
        const val HOURS_BACK = 24
        const val STEP_HOURS = 4
        val PRICE_TTL: Duration = Duration.ofSeconds(10)
        val USD_KRW_TTL: Duration = Duration.ofMinutes(10)
        val ETFS =
            mapOf(
                GlobalIndicatorId.NASDAQ100 to "QQQ",
                GlobalIndicatorId.SEMICONDUCTOR to "SOXX",
                GlobalIndicatorId.DOLLAR to "UUP",
                GlobalIndicatorId.GOLD to "GLD",
                GlobalIndicatorId.OIL to "USO",
                GlobalIndicatorId.KOREA_ETF to "EWY",
            )
        val INDICATORS =
            mapOf(
                GlobalIndicatorId.KOSPI to KOSPI_INDICATOR,
                GlobalIndicatorId.KOSDAQ to "KOSDAQ",
                GlobalIndicatorId.KR_BOND_3Y to "KR_BOND_3Y",
                GlobalIndicatorId.KR_BOND_10Y to "KR_BOND_10Y",
            )
    }
}
