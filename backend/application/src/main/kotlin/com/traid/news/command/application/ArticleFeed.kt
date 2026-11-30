package com.traid.news.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import java.time.Instant

interface ArticleFeed {
    val sourceType: SourceType
    val enabled: Boolean

    fun fetch(
        from: Instant,
        to: Instant,
        targets: List<CollectionTarget>,
    ): FeedResult
}

data class FeedResult(
    val items: List<RawArticle>,
    val truncated: List<TruncatedQuery>,
)

data class RawArticle(
    val sourceType: SourceType,
    val externalKey: ExternalKey,
    val kind: ArticleKind,
    val title: String,
    val summary: String,
    val url: String,
    val publisher: String?,
    val publishedAt: Instant,
    val symbols: Set<Symbol>,
    val market: Market?,
    val language: Language,
    val targetPriority: TargetPriority,
)

data class TruncatedQuery(
    val query: String,
    val oldestReached: Instant,
    val reason: String = CollectArticlesUseCase.GAP_TRUNCATED,
)
