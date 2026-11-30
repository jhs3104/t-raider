package com.traid.evaluation.command.domain.vo

import java.math.BigDecimal
import java.time.LocalDate

data class PriceBar(
    val date: LocalDate,
    val open: BigDecimal,
    val close: BigDecimal,
)

enum class Direction { POSITIVE, NEGATIVE, NEUTRAL }
