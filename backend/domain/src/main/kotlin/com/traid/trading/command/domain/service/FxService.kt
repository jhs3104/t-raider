package com.traid.trading.command.domain.service

import com.traid.common.Market
import java.math.BigDecimal

/** 현지 통화를 원화로 바꾸는 환율. 환산 규칙은 이 한 곳에만 둔다. 국내는 1, 미국은 원/달러. */
object FxService {
    fun rate(
        market: Market,
        usdKrw: BigDecimal,
    ): BigDecimal = if (market == Market.US) usdKrw else BigDecimal.ONE

    /** 원화 환산은 이 곳 하나다. */
    fun toKrw(
        native: BigDecimal,
        rate: BigDecimal,
    ): BigDecimal = native.multiply(rate)

    /** 환율을 모를 수 있을 때. 국내는 늘 1이고 미국은 모르면 null이다(1로 채우지 않는다). */
    fun rateOrNull(
        market: Market,
        usdKrw: BigDecimal?,
    ): BigDecimal? = if (market == Market.US) usdKrw else BigDecimal.ONE

    /** 미국이 아니면 환율을 묻지 않는다(환율 조회가 막혀도 국내 종목은 처리한다). */
    fun rate(
        market: Market,
        usdKrw: () -> BigDecimal,
    ): BigDecimal = if (market == Market.US) usdKrw() else BigDecimal.ONE
}
