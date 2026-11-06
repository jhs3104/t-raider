package com.traid.news.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.util.UUID

enum class SourceType { NAVER_NEWS, DART, EDGAR }

enum class ArticleKind { NEWS, DISCLOSURE }

enum class Language { KO, EN }

/** 어떤 수집 대상으로 들어왔는지. 선언 순서가 우선순위(앞이 높다). */
enum class TargetPriority { HOLDING, WATCHLIST, INDEX_MEMBER, MARKET_KEYWORD }

data class Article(
    val id: UUID,
    val sourceType: SourceType,
    val externalKey: ExternalKey,
    val kind: ArticleKind,
    val title: String,
    val summary: String,
    val url: String,
    val publisher: String?,
    val publishedAt: Instant,
    val collectedAt: Instant,
    val symbols: Set<Symbol>,
    val market: Market?,
    val language: Language,
    val backfill: Boolean,
    /** 같은 기사가 여러 대상에 걸리면 가장 높은 우선순위. */
    val targetPriority: TargetPriority,
)
