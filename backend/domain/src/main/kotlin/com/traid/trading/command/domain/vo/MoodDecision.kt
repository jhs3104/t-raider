package com.traid.trading.command.domain.vo

import java.math.BigDecimal

data class MoodDecision(
    val applied: Boolean,
    val factor: BigDecimal,
    val reason: String?,
    val mood: MoodInput?,
) {
    val blocked: Boolean get() = reason != null
}
