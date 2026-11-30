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
    val targetSymbol: Symbol?,
    val targetMarket: Market,
    val modelId: String,
    val verdict: VerdictView,
    val probability: BigDecimal,
    val withheld: Boolean,
    val reason: String?,
    val publishedAt: Instant,
    val judgedAt: Instant,
    val late: Boolean,
    val backfill: Boolean,
    val promptVersion: String,
)

data class ModelUsageView(
    val modelId: String,
    val enabled: Boolean,
    val callsThisMonth: Int,
    val limit: Int?,
)

data class JudgmentSaved(
    val judgmentId: UUID,
    val articleId: UUID,
    val symbol: Symbol?,
    val market: Market,
    val modelId: String,
)

interface JudgmentQuery {
    fun forArticles(ids: Collection<UUID>): Map<UUID, List<JudgmentView>>

    fun primaryModelId(): String

    fun all(
        from: Instant,
        to: Instant,
    ): List<JudgmentView>

    fun byIds(ids: Collection<UUID>): List<JudgmentView>

    fun primaryStockJudgmentsSince(
        since: Instant,
        until: Instant,
    ): List<JudgmentView> {
        val primary = primaryModelId()
        return all(since, until.plusNanos(1)).filter { it.modelId == primary && it.targetSymbol != null && it.judgedAt.isAfter(since) }
    }

    fun modelUsage(): List<ModelUsageView> = emptyList()
}
