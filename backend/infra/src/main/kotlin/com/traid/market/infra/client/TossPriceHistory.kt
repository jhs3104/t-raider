package com.traid.market.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.market.command.domain.vo.DailyBar
import com.traid.support.toss.TossCandlePage
import com.traid.support.toss.TossClient
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.OffsetDateTime

/** 토스 캔들로 일봉과 분봉을 읽는다. 한 번에 최대 200개이므로 before로 거슬러 올라가며 이어 받는다. */
@Component
@Profile("!fake")
class TossPriceHistory(
    private val toss: TossClient,
) {
    fun dailyBars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar> = collect(market, from, to) { before -> toss.candles(symbol, "1d", PAGE, before) }

    /** 코스피 지수 일봉. */
    fun kospiBars(
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar> = collect(Market.KR, from, to) { before -> toss.indicatorCandles(KOSPI_INDICATOR, "1d", PAGE, before) }

    /** 코스닥 지수 일봉. */
    fun kosdaqBars(
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar> = collect(Market.KR, from, to) { before -> toss.indicatorCandles(KOSDAQ_INDICATOR, "1d", PAGE, before) }

    /** 오래된 봉부터. count는 200으로 제한한다. */
    fun candlePage(
        symbol: Symbol,
        interval: String,
        count: Int,
        before: OffsetDateTime? = null,
    ): TossCandlePage {
        val page = toss.candles(symbol, interval, count.coerceIn(1, PAGE), before)
        return page.copy(candles = page.candles.sortedBy { it.timestamp.toInstant() })
    }

    private fun collect(
        market: Market,
        from: LocalDate,
        to: LocalDate,
        fetch: (OffsetDateTime?) -> TossCandlePage,
    ): List<DailyBar> {
        val zone = market.zone()
        val bars = mutableListOf<DailyBar>()
        var before: OffsetDateTime? = null
        repeat(MAX_PAGES) {
            val page = fetch(before)
            if (page.candles.isEmpty()) return finish(bars, from, to)
            page.candles.forEach { c ->
                val date = c.timestamp.atZoneSameInstant(zone).toLocalDate()
                bars += DailyBar(date, c.open, c.high, c.low, c.close, c.volume)
            }
            val oldest = bars.minOf { it.date }
            val next = page.nextBefore
            if (next == null || !oldest.isAfter(from)) return finish(bars, from, to)
            before = next
        }
        return finish(bars, from, to)
    }

    private fun finish(
        bars: List<DailyBar>,
        from: LocalDate,
        to: LocalDate,
    ) = bars.filter { it.date in from..to }.distinctBy { it.date }.sortedBy { it.date }

    private companion object {
        const val PAGE = 200
        const val MAX_PAGES = 20
    }
}
