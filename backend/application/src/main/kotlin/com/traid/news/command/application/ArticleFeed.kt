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

/** 수집하지 못한 구간 하나. 누락 구간은 [이번 실행의 from, oldestReached]로 기록한다. */
data class TruncatedQuery(
    val query: String,
    val oldestReached: Instant,
    /** TRUNCATED: 검색 결과를 끝까지 넘기지 못함. RATIONED: 호출 한도 배분 때문에 이번 실행에서 대상을 건너뜀. */
    val reason: String = CollectArticlesUseCase.GAP_TRUNCATED,
)
