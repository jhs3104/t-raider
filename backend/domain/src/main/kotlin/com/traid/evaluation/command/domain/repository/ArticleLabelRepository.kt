package com.traid.evaluation.command.domain.repository

import com.traid.common.Market
import com.traid.evaluation.command.domain.entity.ArticleLabel
import com.traid.evaluation.command.domain.vo.LabelTarget
import java.util.UUID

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
