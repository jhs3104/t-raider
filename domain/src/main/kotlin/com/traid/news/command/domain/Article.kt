package com.traid.news.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.util.UUID

/** NAVER_NEWS는 예전에 저장된 기사용이다. 더는 수집하지 않고 목록에서 숨긴다. */
enum class SourceType { NAVER_NEWS, DART, EDGAR, KIS_NEWS_KR, KIS_NEWS_US, YONHAP_RSS }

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
