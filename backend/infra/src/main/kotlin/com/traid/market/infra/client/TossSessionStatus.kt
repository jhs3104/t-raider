package com.traid.market.infra.client

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.common.zone
import com.traid.support.cache.TimedValue
import com.traid.support.toss.TossCalendar
import com.traid.support.toss.TossClient
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

/**
 * 토스 캘린더로 구한 시장 상태. 캘린더는 1시간 캐시하고, 호출이 실패하면 평일을 거래일로 본다.
 * 미국은 정규장 외에 토스 데이마켓(주간거래) 창 안이면 DAY_MARKET이다.
 */
internal class TossSessionStatus(
    private val toss: TossClient,
    private val clock: Clock,
) {
    private val krCalendar = TimedValue<TossCalendar>(clock, CALENDAR_TTL)
    private val usCalendar = TimedValue<TossCalendar>(clock, CALENDAR_TTL)

    fun kr(): SessionStatus {
        val calendar = load(krCalendar) { toss.krCalendar(null) }
        return MarketSessions.status(Market.KR, clock.instant()) { tradingDay(calendar, it) }
    }

    fun us(): SessionStatus {
        val now = clock.instant()
        val calendar = load(usCalendar) { toss.usCalendar(null) }
        val base = MarketSessions.status(Market.US, now) { tradingDay(calendar, it) }
        if (base == SessionStatus.OPEN) return base
        val inDayMarket =
            calendar?.days()?.any { d -> d.dayMarket?.let { (start, end) -> !now.isBefore(start) && now.isBefore(end) } == true } == true
        if (inDayMarket) return SessionStatus.DAY_MARKET
        // 뉴욕 새벽(프리마켓 전)은 "개장 전"이 아니라 마감이다.
        val newYorkTime = now.atZone(Market.US.zone()).toLocalTime()
        return if (base == SessionStatus.PRE_OPEN && newYorkTime < PRE_MARKET_START) SessionStatus.CLOSED else base
    }

    private fun load(
        cache: TimedValue<TossCalendar>,
        fetch: () -> TossCalendar,
    ): TossCalendar? =
        try {
            cache.get(fetch)
        } catch (e: Exception) {
            null
        }

    private fun TossCalendar.days() = listOf(today, previousBusinessDay, nextBusinessDay)

    private fun tradingDay(
        calendar: TossCalendar?,
        date: LocalDate,
    ): Boolean =
        calendar?.days()?.firstOrNull { it.date == date }?.tradingDay
            ?: (date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY)

    private companion object {
        val CALENDAR_TTL: Duration = Duration.ofHours(1)
        val PRE_MARKET_START: LocalTime = LocalTime.of(4, 0)
    }
}
