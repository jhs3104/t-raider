package com.traid.news.command.domain.repository

import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.entity.ArticleAlias
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.SameArticleKey
import java.util.UUID

interface ArticleRepository {
    fun existingKeys(keys: Collection<ExternalKey>): Set<ExternalKey>

    fun save(
        a: Article,
        aliases: List<ArticleAlias> = emptyList(),
    ): Int

    /** 기사 줄은 바꾸지 않는다. */
    fun attachAliases(
        articleId: UUID,
        aliases: List<ArticleAlias>,
    ): Int

    fun findSameArticleCandidates(keys: Collection<SameArticleKey>): List<StoredSameArticle>
}
