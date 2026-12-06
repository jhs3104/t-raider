package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.common.Market
import com.traid.common.MarketSessions
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/**
 * 회의 일정(ADR-0038 1절): 정해진 회의는 정규장 시작 40분 전 하나다. 장중에는 사건 회의가 열린다([EventMeetingService]).
 * ADR-0037의 장중·마감 전 회의는 없앴다.
 */
object TeamMeetingScheduleService {
    val BEFORE_OPEN: Duration = Duration.ofMinutes(40)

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
        val (open, _) = MarketSessions.regularSession(market, date)
        return linkedMapOf(MeetingSlot.PRE_OPEN to open.minus(BEFORE_OPEN).toInstant())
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

    /** 정해진 회의 결정의 유효 기간 끝(ADR-0037 6절: 다음 회의 전까지). 다음 정해진 회의 시각이다. */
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

    /** 사건 회의는 정규장 안에서만 연다(ADR-0038 1절). */
    fun inRegularSession(
        market: Market,
        now: Instant,
        isTradingDay: (LocalDate) -> Boolean,
    ): Boolean {
        val date = MarketSessions.tradingDateOf(market, now)
        if (!isTradingDay(date)) return false
        val (open, close) = MarketSessions.regularSession(market, date)
        return !now.isBefore(open.toInstant()) && now.isBefore(close.toInstant())
    }

    /**
     * 사건 회의 결정의 유효 기간 끝. 다음 사건 회의 시각은 미리 알 수 없어서, 다음 정해진 회의와 그 매매일의 장 마감 가운데 이른 것으로 한다.
     * 같은 종목에 유효한 결정이 겹치면 엔진은 가장 늦게 정한 것만 쓴다(ADR-0038 4절).
     * 장 마감 뒤에 정한 결정은 곧바로 만료된다([at]). 다음 장전 회의까지 남으면 그 회의의 의제에 없던 종목에 하루 묵은 결정이 남는다.
     */
    fun eventValidUntil(
        market: Market,
        at: Instant,
        isTradingDay: (LocalDate) -> Boolean,
    ): Instant {
        val close = MarketSessions.regularSession(market, MarketSessions.tradingDateOf(market, at)).second.toInstant()
        if (!close.isAfter(at)) return at
        val next = nextAfter(market, at, isTradingDay)
        return if (close.isAfter(at) && close.isBefore(next)) close else next
    }
}
