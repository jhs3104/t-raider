package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.MarketTrendDecision
import com.traid.trading.command.domain.vo.MarketTrendGate
import com.traid.trading.command.domain.vo.Rejection
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

/**
 * 시장 추세 관문(ADR-0033, 설계 4절). 그 시장 지수의 마지막 완결 종가가 이동평균 위일 때만 연다.
 * 마지막 완결일의 지수 봉이 없거나 이동평균을 낼 만큼 봉이 없으면 닫는다(모르면 사지 않는다).
 */
object MarketTrendGateService {
    fun decide(
        rule: MarketTrendGate,
        closes: List<DailyClose>,
        lastCompletedDate: LocalDate,
    ): MarketTrendDecision {
        val upTo = closes.filter { !it.date.isAfter(lastCompletedDate) }.sortedBy { it.date }
        val last = upTo.lastOrNull()
        if (last == null || last.date != lastCompletedDate || upTo.size < rule.smaDays) {
            return MarketTrendDecision(false, Rejection.MARKET_TREND_UNKNOWN, last?.date, last?.close, null)
        }
        val sma =
            upTo
                .takeLast(rule.smaDays)
                .fold(BigDecimal.ZERO) { a, c -> a.add(c.close) }
                .divide(BigDecimal(rule.smaDays), MathContext.DECIMAL64)
        val open = last.close > sma
        return MarketTrendDecision(open, if (open) null else Rejection.MARKET_TREND_DOWN, last.date, last.close, sma)
    }
}
