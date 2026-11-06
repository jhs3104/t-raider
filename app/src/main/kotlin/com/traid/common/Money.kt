package com.traid.common

import java.math.BigDecimal

enum class Currency { KRW, USD }

data class Money(
    val amount: BigDecimal,
    val currency: Currency,
)
