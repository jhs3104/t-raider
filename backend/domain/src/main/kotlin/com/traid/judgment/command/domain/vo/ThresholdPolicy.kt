package com.traid.judgment.command.domain.vo

import java.math.BigDecimal

class ThresholdPolicy(
    val default: BigDecimal,
    val perModel: Map<String, BigDecimal> = emptyMap(),
) {
    fun thresholdFor(modelId: String): BigDecimal = perModel[modelId] ?: default
}
