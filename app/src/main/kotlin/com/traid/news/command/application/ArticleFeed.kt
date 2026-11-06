package com.traid.news.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.ArticleKind
import com.traid.news.command.domain.CollectionTarget
import com.traid.news.command.domain.ExternalKey
import com.traid.news.command.domain.Language
import com.traid.news.command.domain.SourceType
import com.traid.news.command.domain.TargetPriority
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

/** Article에서 id, collectedAt, backfill을 뺀 필드. */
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
)
