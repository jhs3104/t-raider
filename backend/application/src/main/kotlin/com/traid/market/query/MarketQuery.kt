package com.traid.market.query

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

data class IndexQuoteView(
    val id: String,
    val label: String,
    val value: BigDecimal?,
    val change: BigDecimal?,
    val changeRate: BigDecimal?,
    val asOf: Instant?,
    val status: SessionStatus?,
    val source: String,
    val configured: Boolean,
)

data class DailyBarView(
    val date: LocalDate,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
)

data class CandleView(
    val time: Instant,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
)

data class CandlePageView(
    val candles: List<CandleView>,
    val nextBefore: Instant?,
)

data class GlobalIndicatorView(
    val id: String,
    val label: String,
    val group: String,
    val groupLabel: String,
    val unit: String,
    val note: String?,
    val value: BigDecimal?,
    val change: BigDecimal?,
    val changeRate: BigDecimal?,
    val asOf: Instant?,
    val granularity: String,
    val series: List<SeriesPointView>,
    val source: String,
    val configured: Boolean,
    val status: String? = null,
    val statusLabel: String? = null,
)

data class SeriesPointView(
    val time: Instant,
    val value: BigDecimal,
)

interface MarketQuery {
    fun indexBoard(): List<IndexQuoteView>

    fun globalIndicators(): List<GlobalIndicatorView>

    fun dailyBars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBarView>

    /** KR은 코스피(토스), 코스닥 종목은 코스닥 지수(토스), US는 나스닥 종합(FRED, 시가=고가=저가=종가). */
    fun benchmarkDailyBars(
        market: Market,
        from: LocalDate,
        to: LocalDate,
        exchange: Exchange? = null,
    ): List<DailyBarView>

    /** count는 최대 200. */
    fun instrumentCandlePage(
        symbol: Symbol,
        interval: String,
        count: Int,
        before: Instant? = null,
    ): CandlePageView
}
