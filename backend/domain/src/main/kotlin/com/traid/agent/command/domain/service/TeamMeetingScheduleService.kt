package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.zone
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** 회의 일정(ADR-0037 3절): 정규장 시작 40분 전, 장중(국내 11:30, 미국 개장 3시간 뒤), 마감 30분 전. */
object TeamMeetingScheduleService {
    val BEFORE_OPEN: Duration = Duration.ofMinutes(40)
    val BEFORE_CLOSE: Duration = Duration.ofMinutes(30)
    val US_MIDDAY_AFTER_OPEN: Duration = Duration.ofHours(3)
    val KR_MIDDAY: LocalTime = LocalTime.of(11, 30)

    /** 예정 시각에서 이만큼 지나면 그 회의는 열지 않는다(앱이 늦게 떴을 때 지난 회의를 몰아 열지 않게). */
    val DUE_WINDOW: Duration = Duration.ofMinutes(30)

    private const val SEARCH_DAYS = 14L

    data class Due(
        val sessionDate: LocalDate,
        val slot: MeetingSlot,
        val at: Instant,
    )

    fun slotTimes(
        market: Market,
        date: LocalDate,
    ): Map<MeetingSlot, Instant> {
        val (open, close) = MarketSessions.regularSession(market, date)
        val midday =
            when (market) {
                Market.KR -> ZonedDateTime.of(date, KR_MIDDAY, market.zone())
                Market.US -> open.plus(US_MIDDAY_AFTER_OPEN)
            }
        return linkedMapOf(
            MeetingSlot.PRE_OPEN to open.minus(BEFORE_OPEN).toInstant(),
            MeetingSlot.MIDDAY to midday.toInstant(),
            MeetingSlot.PRE_CLOSE to close.minus(BEFORE_CLOSE).toInstant(),
        )
    }

    fun due(
        market: Market,
        now: Instant,
        isTradingDay: (LocalDate) -> Boolean,
    ): Due? {
        val date = MarketSessions.tradingDateOf(market, now)
        if (!isTradingDay(date)) return null
        return slotTimes(market, date)
            .entries
            .lastOrNull { (_, at) -> !now.isBefore(at) && now.isBefore(at.plus(DUE_WINDOW)) }
            ?.let { Due(date, it.key, it.value) }
    }

    /** 결정의 유효 기간 끝(ADR-0037 6절: 다음 회의 전까지). */
    fun nextAfter(
        market: Market,
        at: Instant,
        isTradingDay: (LocalDate) -> Boolean,
    ): Instant {
        var date = MarketSessions.tradingDateOf(market, at)
        repeat(SEARCH_DAYS.toInt()) {
            if (isTradingDay(date)) {
                slotTimes(market, date).values.firstOrNull { it.isAfter(at) }?.let { return it }
            }
            date = date.plusDays(1)
        }
        return at.plus(Duration.ofDays(SEARCH_DAYS))
    }
}
