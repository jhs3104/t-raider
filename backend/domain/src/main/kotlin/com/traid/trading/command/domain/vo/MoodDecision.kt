package com.traid.trading.command.domain.vo

import java.math.BigDecimal

/** 분위기 관문의 결과. 통과하면 크기 배수 [factor]이고, 막히면 [reason]이 있다. [mood]는 관문이 본 분위기(없으면 null). */
data class MoodDecision(
    val applied: Boolean,
    val factor: BigDecimal,
    val reason: String?,
    val mood: MoodInput?,
) {
    val blocked: Boolean get() = reason != null
}
