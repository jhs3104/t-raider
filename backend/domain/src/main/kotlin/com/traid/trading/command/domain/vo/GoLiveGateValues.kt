package com.traid.trading.command.domain.vo

import java.math.BigDecimal

/** ADR-0016 통과 기준 한 항목. */
data class GoLiveCriterion(
    val id: String,
    val title: String,
    val current: BigDecimal?,
    val target: BigDecimal?,
    val unit: String,
    val met: Boolean,
    val note: String,
    /** 꺼진 뉴스 경로의 조건 2는 보이기만 하고 통과를 막지 않는다(ADR-0021 11절). */
    val required: Boolean = true,
)

/** 규칙 파일을 읽지 못하면 둘 다 켜진 것으로 본다(fail closed). */
data class NewsPaths(
    val judgment: Boolean,
    val opinion: Boolean,
) {
    companion object {
        val BOTH = NewsPaths(judgment = true, opinion = true)
    }
}

data class OpinionSampleFacts(
    val modelId: String,
    val promptVersion: String,
    val scored: Int,
    val meanNetExcess5d: BigDecimal?,
    val ci95LowerNetExcess5d: BigDecimal?,
    val distinctSymbols: Int,
    val distinctDays: Int,
)

data class ModelCheckFacts(
    val labeledKr: Int,
    val labeledUs: Int,
    val targetPerMarket: Int,
    val done: Boolean,
)

data class JudgmentSampleFacts(
    val modelId: String,
    val scored: Int,
    val meanNetExcess5d: BigDecimal?,
    val ci95LowerNetExcess5d: BigDecimal?,
    val distinctSymbols: Int,
    val distinctDays: Int,
    val costKrPct: BigDecimal,
    val costUsPct: BigDecimal,
)

data class PaperFacts(
    val paperDays: Long,
    val firstOrder: String?,
    val ordersTotal: Int,
    val closedTrades: Int,
    val netPnlKrw: BigDecimal,
    val ordersWithoutRecord: Int,
    /** 0보다 크면 순손익을 믿을 수 없다. */
    val pendingFxSettlements: Int,
)
