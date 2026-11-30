package com.traid.news.query

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.util.UUID

enum class SourceTypeView { NAVER_NEWS, DART, EDGAR, KIS_NEWS_KR, KIS_NEWS_US, YONHAP_RSS }

enum class LanguageView { KO, EN }

enum class TargetPriorityView { HOLDING, WATCHLIST, INDEX_MEMBER, MARKET_KEYWORD }

data class ArticleFilter(
    val market: Market? = null,
    val symbols: Set<Symbol>? = null,
    val ids: Set<UUID>? = null,
    val publishedFrom: Instant? = null,
)

data class ArticleView(
    val id: UUID,
    val title: String,
    val summary: String,
    val url: String,
    val sourceType: SourceTypeView,
    val publisher: String?,
    val publishedAt: Instant,
    val symbols: Set<Symbol>,
    val market: Market?,
    val language: LanguageView,
    val backfill: Boolean,
    val targetPriority: TargetPriorityView,
)

data class ArticleSourceView(
    val sourceType: SourceTypeView,
    val url: String,
    val collectedAt: Instant,
)

data class SourceCollectionView(
    val source: SourceTypeView,
    val lastCollectedUntil: Instant,
)

data class CollectionGapView(
    val source: SourceTypeView,
    val query: String?,
    val from: Instant,
    val to: Instant,
    val reason: String,
    val recordedAt: Instant,
)

interface ArticleQuery {
    fun recentCandidates(
        since: Instant,
        limit: Int,
    ): List<ArticleView>

    fun byIds(ids: Collection<UUID>): List<ArticleView>

    fun recent(
        filter: ArticleFilter,
        page: Int,
        size: Int,
    ): List<ArticleView>

    fun otherSources(articleIds: Collection<UUID>): Map<UUID, List<ArticleSourceView>> = emptyMap()

    fun collectionCursors(): List<SourceCollectionView> = emptyList()

    fun recentGaps(limit: Int): List<CollectionGapView> = emptyList()
}
