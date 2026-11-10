package com.traid.judgment.query

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** direction은 UP, DOWN, NEUTRAL. withheld는 조회 시점의 모델별 기준값으로 정한다. */
data class ChartJudgmentView(
    val id: UUID,
    val symbol: Symbol,
    val market: Market,
    /** KOSPI, KOSDAQ, NASDAQ, NYSE, AMEX. 모르면 null. */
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
    /** 화면에 보이는 방향 이름. */
    val directionLabel: String
        get() =
            when (direction) {
                "UP" -> "상승"
                "DOWN" -> "하락"
                else -> "중립"
            }
}

/** 다른 영역에 공개하는 차트 판정 조회. */
interface ChartJudgmentQuery {
    /** 최근 판정부터. */
    fun forSymbol(
        symbol: Symbol,
        limit: Int,
    ): List<ChartJudgmentView>

    /** judgedAt이 from 이후인 판정 전부. */
    fun since(from: Instant): List<ChartJudgmentView>
}
