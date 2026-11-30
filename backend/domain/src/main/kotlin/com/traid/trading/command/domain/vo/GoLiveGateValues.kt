package com.traid.trading.command.domain.vo

import java.math.BigDecimal

/** 통과 기준 한 항목 (ADR-0016). */
data class GoLiveCriterion(
    val id: String,
    val title: String,
    val current: BigDecimal?,
    val target: BigDecimal?,
    val unit: String,
    val met: Boolean,
    val note: String,
    /**
     * 통과에 필요한 항목인가. 조건 2는 매매에 켠 뉴스 기반 진입 경로마다다(ADR-0016 변경, ADR-0021 11절): 꺼진 경로의 기준은 비교용으로 보이지만
     * 통과를 막지 않는다.
     */
    val required: Boolean = true,
)

/** 매매에 켠 뉴스 기반 진입 경로. 규칙 파일을 읽지 못하면 둘 다 켜진 것으로 본다(fail closed). */
data class NewsPaths(
    val judgment: Boolean,
    val opinion: Boolean,
) {
    companion object {
        val BOTH = NewsPaths(judgment = true, opinion = true)
    }
}

/** 의견 경로의 채점된 buy 의견 표본(조건 2b). 수익률은 소수 비율이다. */
data class OpinionSampleFacts(
    val modelId: String,
    val promptVersion: String,
    val scored: Int,
    val meanNetExcess5d: BigDecimal?,
    val ci95LowerNetExcess5d: BigDecimal?,
    val distinctSymbols: Int,
    val distinctDays: Int,
)

/** 판정 모델 확인 관문의 진행(없으면 시작 전). */
data class ModelCheckFacts(
    val labeledKr: Int,
    val labeledUs: Int,
    val targetPerMarket: Int,
    val done: Boolean,
)

/** 주 판정자의 채점된 판정 표본. 수익률은 소수 비율(0.01 = 1%)이다. */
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
    /** 환율을 몰라서 원화로 확정하지 못한 체결 수. 0보다 크면 순손익을 믿을 수 없다. */
    val pendingFxSettlements: Int,
)
