package com.traid.evaluation.command.domain.entity

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 차트 판정 하나의 5거래일 결과. 한 번 저장하면 고치지 않는다. */
data class ChartOutcome(
    val judgmentId: UUID,
    val modelId: String,
    val market: Market,
    val probability: BigDecimal,
    val withheld: Boolean,
    val asOfBar: LocalDate,
    val endBar: LocalDate,
    val return5d: BigDecimal,
    val benchmarkReturn5d: BigDecimal,
    val excess5d: BigDecimal,
    val hit: Boolean,
    val evaluatedAt: Instant,
)
