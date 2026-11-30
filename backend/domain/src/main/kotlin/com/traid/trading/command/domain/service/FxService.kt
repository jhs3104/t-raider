package com.traid.trading.command.domain.service

import com.traid.common.Market
import java.math.BigDecimal

/** 원화 환산 규칙은 이 한 곳에만 둔다. */
object FxService {
    fun rate(
        market: Market,
        usdKrw: BigDecimal,
    ): BigDecimal = if (market == Market.US) usdKrw else BigDecimal.ONE

    fun toKrw(
        native: BigDecimal,
        rate: BigDecimal,
    ): BigDecimal = native.multiply(rate)

    /** 미국은 모르면 null이다(1로 채우지 않는다). */
    fun rateOrNull(
        market: Market,
        usdKrw: BigDecimal?,
    ): BigDecimal? = if (market == Market.US) usdKrw else BigDecimal.ONE

    fun rate(
        market: Market,
        usdKrw: () -> BigDecimal,
    ): BigDecimal = if (market == Market.US) usdKrw() else BigDecimal.ONE
}
