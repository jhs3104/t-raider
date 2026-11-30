package com.traid.news.command.domain.vo

import com.traid.common.Market
import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.entity.ArticleAlias
import java.time.Instant

/** 같은 기사인지 가르는 값. 시장, 정규화한 제목, 초 단위로 자른 발행 시각. */
data class SameArticleKey(
    val market: Market?,
    val title: String,
    val publishedAt: Instant,
)

/** 같은 기사 묶음을 합친 결과. 저장할 기사 줄 하나와 대표가 아닌 사본들의 다른 출처. */
data class MergedArticle(
    val article: Article,
    val aliases: List<ArticleAlias>,
)
