package com.traid.market.command.domain.vo

import java.math.BigDecimal
import java.time.LocalDate

data class DailyBar(
    val date: LocalDate,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
)
