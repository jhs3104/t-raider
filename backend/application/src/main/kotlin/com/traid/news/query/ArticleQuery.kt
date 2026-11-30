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
    /** 이 시각 이후(같은 시각 포함)에 발행된 기사만. null이면 하한이 없다. */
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

/** 같은 기사의 다른 출처 하나(ADR-0025). 기사 줄에 합쳐진 사본이 어디서 왔고 링크가 무엇이었는지. */
data class ArticleSourceView(
    val sourceType: SourceTypeView,
    val url: String,
    val collectedAt: Instant,
)

/** 출처별로 마지막으로 수집을 끝낸 시각. 한 번도 성공하지 못한 출처는 없다. */
data class SourceCollectionView(
    val source: SourceTypeView,
    val lastCollectedUntil: Instant,
)

/** 수집하다 못 가져온 구간. */
data class CollectionGapView(
    val source: SourceTypeView,
    val query: String?,
    val from: Instant,
    val to: Instant,
    val reason: String,
    val recordedAt: Instant,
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

    /** 기사마다 같은 기사의 다른 출처, 수집 순. 기사 줄 자신은 들어 있지 않다. 다른 출처가 없는 기사는 빠진다. */
    fun otherSources(articleIds: Collection<UUID>): Map<UUID, List<ArticleSourceView>> = emptyMap()

    /** 출처별 수집 커서(마지막 수집 시각). */
    fun collectionCursors(): List<SourceCollectionView> = emptyList()

    /** 최근에 기록된 수집 누락 구간, 최신 먼저. */
    fun recentGaps(limit: Int): List<CollectionGapView> = emptyList()
}
