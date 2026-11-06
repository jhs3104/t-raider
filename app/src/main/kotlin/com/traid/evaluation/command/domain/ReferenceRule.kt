package com.traid.evaluation.command.domain

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.zone
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

data class Reference(
    val day: LocalDate,
    val price: BigDecimal,
    val kind: Kind,
) {
    enum class Kind { OPEN, CLOSE }
}

/** ADR 0009. 거래일은 일봉이 있는 날짜로 판단하므로 휴장일은 자동으로 건너뛴다. */
object ReferenceRule {
    /** 발행 시각 이후 정규장이 끝나지 않은 첫 거래일. 그런 일봉이 아직 없으면 null. */
    fun reference(
        publishedAt: Instant,
        market: Market,
        bars: List<PriceBar>,
    ): Reference? {
        for (bar in bars.sortedBy { it.date }) {
            val (open, close) = MarketSessions.regularSession(market, bar.date)
            val at = publishedAt.atZone(market.zone())
            if (!at.isBefore(close)) continue
            return if (at.isBefore(open)) {
                Reference(bar.date, bar.open, Reference.Kind.OPEN)
            } else {
                Reference(bar.date, bar.close, Reference.Kind.CLOSE)
            }
        }
        return null
    }

    /** 기준일 다음 k번째 거래일. 아직 일봉이 없으면 null. */
    fun horizonDate(
        bars: List<PriceBar>,
        r: LocalDate,
        k: Int,
    ): LocalDate? =
        bars
            .map { it.date }
            .filter { it.isAfter(r) }
            .sorted()
            .getOrNull(k - 1)

    /** 기준일 다음 k번째 거래일 종가. 아직 없으면 null. */
    fun horizonClose(
        bars: List<PriceBar>,
        r: LocalDate,
        k: Int,
    ): BigDecimal? {
        val date = horizonDate(bars, r, k) ?: return null
        return bars.first { it.date == date }.close
    }
}
