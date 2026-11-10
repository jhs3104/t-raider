package com.traid.market.query

import com.traid.common.Exchange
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

/** 봉 한 쪽. candles는 오래된 봉부터, nextBefore는 더 이전 봉을 받을 때 쓰는 기준 시각(없으면 null). */
data class CandlePageView(
    val candles: List<CandleView>,
    val nextBefore: Instant?,
)

/** 글로벌 지표 한 장. id는 GlobalIndicatorId 상수 이름, group은 IndicatorGroup 상수 이름, granularity는 "INTRADAY" 또는 "DAILY". */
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
    /** 오래된 것부터. */
    val series: List<SeriesPointView>,
    val source: String,
    val configured: Boolean,
    /** SessionStatus 상수 이름과 라벨. 장이 없는 지표는 null. */
    val status: String? = null,
    val statusLabel: String? = null,
)

data class SeriesPointView(
    val time: Instant,
    val value: BigDecimal,
)

/** 다른 컨텍스트에 공개하는 시세 조회. */
interface MarketQuery {
    /** 미국 → 야간선물 → 코스피 순서. */
    fun indexBoard(): List<IndexQuoteView>

    /** GlobalIndicatorId 선언 순서(묶음 순서 포함)로 전부. */
    fun globalIndicators(): List<GlobalIndicatorView>

    /** from..to(양끝 포함) 일봉, 오래된 날짜부터. */
    fun dailyBars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBarView>

    /**
     * KR은 코스피(토스), US는 나스닥 종합(FRED, 시가=고가=저가=종가).
     * exchange가 코스닥이면 KR 벤치마크로 코스닥 지수(토스)를 쓴다. 그 밖의 거래소는 시장 기본값이다.
     */
    fun benchmarkDailyBars(
        market: Market,
        from: LocalDate,
        to: LocalDate,
        exchange: Exchange? = null,
    ): List<DailyBarView>

    /** interval은 "1m" 또는 "1d". 오래된 봉부터, count는 최대 200. before를 주면 그 시각 이전 봉을 준다. */
    fun instrumentCandlePage(
        symbol: Symbol,
        interval: String,
        count: Int,
        before: Instant? = null,
    ): CandlePageView
}
