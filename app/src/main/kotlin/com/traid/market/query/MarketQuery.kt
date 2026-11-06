package com.traid.market.query

import com.traid.common.Market
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** id는 IndexId 상수 이름(NASDAQ_COMPOSITE, SP500, NASDAQ100, KOSPI200_NIGHT_FUTURES, KOSPI). */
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

/** 다른 컨텍스트에 공개하는 시세 조회. */
interface MarketQuery {
    /** 미국 → 야간선물 → 코스피 순서. */
    fun indexBoard(): List<IndexQuoteView>

    /** from..to(양끝 포함) 일봉, 오래된 날짜부터. */
    fun dailyBars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBarView>

    /** KR은 코스피(토스), US는 나스닥 종합(FRED, 시가=고가=저가=종가). */
    fun benchmarkDailyBars(
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBarView>

    /** interval은 "1m" 또는 "1d". 오래된 봉부터, count는 최대 200. */
    fun instrumentCandles(
        symbol: Symbol,
        interval: String,
        count: Int,
    ): List<CandleView>
}
