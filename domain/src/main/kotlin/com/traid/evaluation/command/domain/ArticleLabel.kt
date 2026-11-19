package com.traid.evaluation.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.util.UUID

/** 사람이 정한 정답. 모델 판정(Verdict)과는 다른 타입이라 섞이지 않는다. */
enum class LabelValue { POSITIVE, NEGATIVE, NEUTRAL }

/** 정답을 붙이는 대상: 종목, 또는 종목이 null이면 그 시장 전체. */
data class LabelTarget(
    val symbol: Symbol?,
    val market: Market,
)

/**
 * 정답 표시. (기사, 대상)마다 현재 값 하나만 둔다. 고치면 값과 labeledAt이 바뀌고 revision이 오른다.
 * 모델 판정과 달리 사람이 정한 사실이라 고칠 수 있다.
 */
class ArticleLabel(
    val articleId: UUID,
    val target: LabelTarget,
    label: LabelValue,
    labeledAt: Instant,
    note: String? = null,
    revision: Int = 1,
) {
    var label: LabelValue = label
        private set
    var labeledAt: Instant = labeledAt
        private set
    var note: String? = note?.trim()?.ifEmpty { null }
        private set
    var revision: Int = revision
        private set

    init {
        require(revision >= 1) { "revision must be >= 1" }
        require((this.note?.length ?: 0) <= NOTE_MAX) { "note too long" }
    }

    fun relabel(
        label: LabelValue,
        at: Instant,
        note: String? = this.note,
    ) {
        val cleaned = note?.trim()?.ifEmpty { null }
        require((cleaned?.length ?: 0) <= NOTE_MAX) { "note too long" }
        this.label = label
        this.labeledAt = at
        this.note = cleaned
        this.revision += 1
    }

    companion object {
        const val NOTE_MAX = 500
    }
}

interface ArticleLabelRepository {
    /** (기사, 대상)이 같은 표시가 있으면 덮어쓴다. */
    fun save(label: ArticleLabel)

    fun find(
        articleId: UUID,
        target: LabelTarget,
    ): ArticleLabel?

    /** 지웠으면 true. */
    fun delete(
        articleId: UUID,
        target: LabelTarget,
    ): Boolean

    /** 최근에 표시한(labeledAt) 순. */
    fun recent(limit: Int): List<ArticleLabel>

    fun all(): List<ArticleLabel>

    /** articleIds 중 이미 표시한 (기사, 대상). */
    fun labeledPairs(articleIds: Collection<UUID>): Set<Pair<UUID, LabelTarget>>

    fun countByMarket(): Map<Market, Int>
}
