package com.traid.news.command.domain.vo

import com.traid.common.Market
import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.entity.ArticleAlias
import java.time.Instant

data class SameArticleKey(
    val market: Market?,
    val title: String,
    val publishedAt: Instant,
)

data class MergedArticle(
    val article: Article,
    val aliases: List<ArticleAlias>,
)
