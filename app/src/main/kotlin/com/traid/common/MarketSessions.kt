package com.traid.common

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

enum class SessionStatus(
    val label: String,
) {
    PRE_OPEN("개장 전"),
    OPEN("장중"),
    DAY_MARKET("주간거래"),
    CLOSED("마감"),
    HOLIDAY("휴장"),
}

object MarketSessions {
    fun regularSession(
        market: Market,
        date: LocalDate,
    ): Pair<ZonedDateTime, ZonedDateTime> {
        val (open, close) =
            when (market) {
                Market.KR -> LocalTime.of(9, 0) to LocalTime.of(15, 30)
                Market.US -> LocalTime.of(9, 30) to LocalTime.of(16, 0)
            }
        val zone = market.zone()
        return ZonedDateTime.of(date, open, zone) to ZonedDateTime.of(date, close, zone)
    }

    fun tradingDateOf(
        market: Market,
        instant: Instant,
    ): LocalDate = instant.atZone(market.zone()).toLocalDate()

    fun status(
        market: Market,
        now: Instant,
        isTradingDay: (LocalDate) -> Boolean,
    ): SessionStatus {
        val date = tradingDateOf(market, now)
        if (!isTradingDay(date)) return SessionStatus.HOLIDAY
        val (open, close) = regularSession(market, date)
        val at = now.atZone(market.zone())
        return when {
            at.isBefore(open) -> SessionStatus.PRE_OPEN
            at.isBefore(close) -> SessionStatus.OPEN
            else -> SessionStatus.CLOSED
        }
    }
}
