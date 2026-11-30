package com.traid.evaluation.command.domain.entity

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * 판정 하나의 결과. 아직 오지 않은 horizon은 null이고 나중에 같은 judgmentId로 덮어쓴다.
 * 집계가 판정 컨텍스트를 다시 부르지 않도록 모델·시장·확률·보류·늦은 판정 여부를 같이 담는다.
 */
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
    /** 판정이 기준 가격 시각보다 먼저 끝났는가(매매 가능 판정). 이 필드가 생기기 전의 행은 null. */
    val actionable: Boolean? = null,
)
