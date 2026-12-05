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

/** 켜진 진입 경로. 규칙 파일을 읽지 못하면 [ALL]로 본다(fail closed: 필수 항목이 늘기만 한다). */
data class EntryPaths(
    val judgment: Boolean,
    val opinion: Boolean,
    /** 켜진 진입 경로 가운데 측정(ADR-0033·0034)을 넘어야 하는 것의 규칙 ID. 무엇이 들어가는지는 [of]가 정한다. */
    val measured: List<String> = emptyList(),
) {
    companion object {
        fun of(rules: RuleSet): EntryPaths =
            EntryPaths(
                judgment = rules.entry.enabled,
                opinion = rules.opinion.enabled,
                measured = chartPaths(rules).filter { it.second }.map { it.first },
            )

        /** 측정 통과가 필요한 차트 진입 경로와 켜짐 여부. [of]와 [ALL]이 이 목록 하나를 쓴다. */
        private fun chartPaths(rules: RuleSet): List<Pair<String, Boolean>> =
            listOf(
                rules.breakout.id to rules.breakout.enabled,
                rules.pullback.id to rules.pullback.enabled,
                rules.rebound.id to rules.rebound.enabled,
            )

        val ALL =
            EntryPaths(
                judgment = true,
                opinion = true,
                measured = chartPaths(RuleSet(version = "unread", primaryModel = "unread")).map { it.first },
            )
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
