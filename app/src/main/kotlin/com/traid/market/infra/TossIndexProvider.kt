package com.traid.market.infra

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.zone
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.IndexId
import com.traid.market.command.domain.IndexQuote
import com.traid.support.toss.TossClient
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 코스피. 현재가는 market-indicators 가격, 전일 종가는 현재가가 속한 날짜(KST)보다 앞선 가장 최근 일봉 종가다.
 * 장 상태의 휴장 여부는 토스 KR 캘린더의 오늘 세션으로 판단하고, 캘린더 호출이 실패하면 평일을 거래일로 본다.
 */
@Component
@Profile("!fake")
class TossIndexProvider(
    private val toss: TossClient,
    private val clock: Clock,
) : IndexQuoteProvider {
    override fun supports(id: IndexId) = id == IndexId.KOSPI

    override fun quote(id: IndexId): IndexQuote {
        if (!toss.enabled) return IndexQuote.unconfigured(id, "토스 키 미설정")
        val now = clock.instant()
        val today = MarketSessions.tradingDateOf(Market.KR, now)
        val price = toss.indicatorPrices(listOf(KOSPI)).firstOrNull() ?: error("코스피 현재가 없음")
        // 휴장·장 시작 전에는 현재가가 직전 거래일 종가다. 기준은 현재가가 속한 날짜(KST)보다 앞선 최신 일봉이다.
        val priceDate = price.timestamp?.atZoneSameInstant(Market.KR.zone())?.toLocalDate() ?: today
        val previousClose =
            toss
                .indicatorCandles(KOSPI, "1d", 5)
                .candles
                .firstOrNull {
                    it.timestamp
                        .atZoneSameInstant(Market.KR.zone())
                        .toLocalDate()
                        .isBefore(priceDate)
                }?.close
        val change = previousClose?.let { price.lastPrice - it }
        val rate = previousClose?.let { IndexQuote.rateOf(price.lastPrice, it) }
        val tradingDay = tradingDayToday()
        return IndexQuote(
            id = id,
            value = price.lastPrice,
            change = change,
            changeRate = rate,
            asOf = price.timestamp?.toInstant() ?: now,
            status = MarketSessions.status(Market.KR, now) { tradingDay },
            source = "토스증권",
            configured = true,
        )
    }

    private fun tradingDayToday(): Boolean {
        val today = MarketSessions.tradingDateOf(Market.KR, clock.instant())
        return try {
            toss.krCalendar(null).today.tradingDay
        } catch (e: Exception) {
            isWeekday(today)
        }
    }

    private fun isWeekday(date: LocalDate) = date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY

    private companion object {
        const val KOSPI = "KOSPI"
    }
}
