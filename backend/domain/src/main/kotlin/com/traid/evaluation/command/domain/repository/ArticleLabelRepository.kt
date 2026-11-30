package com.traid.evaluation.command.domain.repository

import com.traid.common.Market
import com.traid.evaluation.command.domain.entity.ArticleLabel
import com.traid.evaluation.command.domain.vo.LabelTarget
import java.util.UUID

interface ArticleLabelRepository {
    fun save(label: ArticleLabel)

    fun find(
        articleId: UUID,
        target: LabelTarget,
    ): ArticleLabel?

    fun delete(
        articleId: UUID,
        target: LabelTarget,
    ): Boolean

    fun recent(limit: Int): List<ArticleLabel>

    fun all(): List<ArticleLabel>

    fun labeledPairs(articleIds: Collection<UUID>): Set<Pair<UUID, LabelTarget>>

    fun countByMarket(): Map<Market, Int>
}
