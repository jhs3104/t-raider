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

/**
 * 판정을 저장했다는 알림 (ADR-0021 8절). 공개 형이라 판정의 공개 조회 패키지에 둔다.
 * 판정 내용(방향, 확률, 근거)은 싣지 않는다. 받는 쪽이 [JudgmentQuery]로 다시 읽는다.
 */
data class JudgmentSaved(
    val judgmentId: UUID,
    val articleId: UUID,
    /** 시장 전체 판정이면 null. */
    val symbol: Symbol?,
    val market: Market,
    val modelId: String,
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
    fun byIds(ids: Collection<UUID>): List<JudgmentView>

    /** [since] 뒤(같은 시각 제외) [until] 이하에 저장된 주 판정자의 종목 판정, 오래된 것부터. 시장 전체 판정은 뺀다 (ADR-0021 1절). */
    fun primaryStockJudgmentsSince(
        since: Instant,
        until: Instant,
    ): List<JudgmentView> {
        val primary = primaryModelId()
        return all(since, until.plusNanos(1)).filter { it.modelId == primary && it.targetSymbol != null && it.judgedAt.isAfter(since) }
    }

    /** 등록된 판정 모델마다 켜짐 여부와 이번 달(서울 기준) 호출 수. */
    fun modelUsage(): List<ModelUsageView> = emptyList()
}
