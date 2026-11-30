package com.traid.judgment.query

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** withheld는 조회 시점의 모델별 기준값으로 정한다. */
data class ChartJudgmentView(
    val id: UUID,
    val symbol: Symbol,
    val market: Market,
    val exchange: String?,
    val asOfBar: LocalDate,
    val modelId: String,
    val promptVersion: String,
    val direction: String,
    val probability: BigDecimal,
    val withheld: Boolean,
    val reasons: List<String>,
    val keyLevel: Double?,
    val judgedAt: Instant,
) {
    val directionLabel: String
        get() =
            when (direction) {
                "UP" -> "상승"
                "DOWN" -> "하락"
                else -> "중립"
            }
}

interface ChartJudgmentQuery {
    fun forSymbol(
        symbol: Symbol,
        limit: Int,
    ): List<ChartJudgmentView>

    fun since(from: Instant): List<ChartJudgmentView>
}
