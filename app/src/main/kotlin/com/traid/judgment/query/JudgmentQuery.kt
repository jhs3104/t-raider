package com.traid.judgment.query

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

enum class VerdictView(
    val label: String,
) {
    POSITIVE("호재"),
    NEGATIVE("악재"),
    NEUTRAL("중립"),
}

data class JudgmentView(
    val id: UUID,
    val articleId: UUID,
    /** 시장 전체 판정이면 null. */
    val targetSymbol: Symbol?,
    val targetMarket: Market,
    val modelId: String,
    val verdict: VerdictView,
    val probability: BigDecimal,
    /** 확률이 그 모델의 기준값보다 낮으면 true(판단 보류). */
    val withheld: Boolean,
    val reason: String?,
    val publishedAt: Instant,
    val judgedAt: Instant,
    val late: Boolean,
    val backfill: Boolean,
)

/** 다른 컨텍스트에 공개하는 판정 조회. */
interface JudgmentQuery {
    fun forArticles(ids: Collection<UUID>): Map<UUID, List<JudgmentView>>

    fun primaryModelId(): String

    /** from 이상 to 미만에 판정한(judgedAt) 판정 전부. */
    fun all(
        from: Instant,
        to: Instant,
    ): List<JudgmentView>
}
