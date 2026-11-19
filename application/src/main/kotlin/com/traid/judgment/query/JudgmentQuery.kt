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
    val promptVersion: String,
)

/** 판정 모델 한 개의 이번 달 사용량. limit이 null이면 한도가 없다. */
data class ModelUsageView(
    val modelId: String,
    val enabled: Boolean,
    val callsThisMonth: Int,
    val limit: Int?,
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

    /** ID로 찾은 판정. 없는 ID는 건너뛴다. */
    fun byIds(ids: Collection<UUID>): List<JudgmentView> = emptyList()

    /** 등록된 판정 모델마다 켜짐 여부와 이번 달(서울 기준) 호출 수. */
    fun modelUsage(): List<ModelUsageView> = emptyList()
}
