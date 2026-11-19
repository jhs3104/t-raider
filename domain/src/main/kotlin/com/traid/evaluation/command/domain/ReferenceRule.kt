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

    /** 기준 가격이 나오는 시각. 시가 기준이면 정규장 시작, 종가 기준이면 정규장 종료. */
    fun referencePriceTime(
        market: Market,
        reference: Reference,
    ): Instant {
        val (open, close) = MarketSessions.regularSession(market, reference.day)
        return (if (reference.kind == Reference.Kind.OPEN) open else close).toInstant()
    }

    /** 판정이 기준 가격 시각보다 먼저 끝났는가. 이 판정만 그 기준 가격으로 실제 매매할 수 있었다. */
    fun actionable(
        judgedAt: Instant,
        market: Market,
        reference: Reference,
    ): Boolean = judgedAt.isBefore(referencePriceTime(market, reference))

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
}
