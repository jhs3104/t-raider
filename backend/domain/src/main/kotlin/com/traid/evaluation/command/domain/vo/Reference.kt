package com.traid.evaluation.command.domain.vo

import java.math.BigDecimal
import java.time.LocalDate

data class Reference(
    val day: LocalDate,
    val price: BigDecimal,
    val kind: Kind,
) {
    enum class Kind { OPEN, CLOSE }
}
