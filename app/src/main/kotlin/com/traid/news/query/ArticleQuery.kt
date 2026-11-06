package com.traid.news.query

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.util.UUID

enum class SourceTypeView { NAVER_NEWS, DART, EDGAR }

enum class LanguageView { KO, EN }

enum class TargetPriorityView { HOLDING, WATCHLIST, INDEX_MEMBER, MARKET_KEYWORD }

data class ArticleFilter(
    val market: Market? = null,
    val symbols: Set<Symbol>? = null,
    val ids: Set<UUID>? = null,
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

/** 다른 컨텍스트에 공개하는 기사 조회. 판정을 이미 했는지는 news가 모른다. */
interface ArticleQuery {
    /** since 이후 발행된 기사, 최신 먼저. */
    fun recentCandidates(
        since: Instant,
        limit: Int,
    ): List<ArticleView>

    fun byIds(ids: Collection<UUID>): List<ArticleView>

    /** 최신 먼저. page는 0부터. */
    fun recent(
        filter: ArticleFilter,
        page: Int,
        size: Int,
    ): List<ArticleView>
}
