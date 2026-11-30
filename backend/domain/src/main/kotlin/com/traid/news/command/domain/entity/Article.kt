package com.traid.news.command.domain.entity

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import java.time.Instant
import java.util.UUID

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
