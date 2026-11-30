package com.traid.evaluation.command.domain.entity

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 아직 오지 않은 horizon은 null이고 나중에 같은 judgmentId로 덮어쓴다. */
data class Outcome(
    val judgmentId: UUID,
    val modelId: String,
    val market: Market,
    val probability: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val referenceDay: LocalDate,
    val referencePrice: BigDecimal,
    val return1d: BigDecimal?,
    val return5d: BigDecimal?,
    val excess1d: BigDecimal?,
    val excess5d: BigDecimal?,
    val hit1d: Boolean?,
    val hit5d: Boolean?,
    val evaluatedAt: Instant,
    val actionable: Boolean? = null,
)
