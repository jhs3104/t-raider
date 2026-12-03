package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

/**
 * 그 시장의 마지막 완결 일봉 날짜(ADR-0020). 정규장이 끝난 거래일이면 그날이고, 개장 전·장중·휴장이면 그 앞 거래일이다.
 * 차트 신호 훑기([DailyBarScanner])와 시장 추세 관문이 이 함수 하나를 쓴다. 날짜가 어긋나면 관문이 조용히 닫힌다.
 * 달력을 읽지 못하면 주말만 쉬는 날로 본다.
 */
object CompletedBarDate {
    private const val LOOKBACK_DAYS = 10
    private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    fun of(
        market: Market,
        now: Instant,
        calendar: TradingCalendar,
    ): LocalDate {
        fun tradingDay(date: LocalDate): Boolean =
            runCatching { calendar.isTradingDay(market, date) }.getOrDefault(
                date.dayOfWeek !in WEEKEND,
            )
        val today = MarketSessions.tradingDateOf(market, now)
        if (MarketSessions.status(market, now) { tradingDay(it) } == SessionStatus.CLOSED) return today
        var d = today.minusDays(1)
        repeat(LOOKBACK_DAYS) {
            if (tradingDay(d)) return d
            d = d.minusDays(1)
        }
        return today.minusDays(1)
    }
}
