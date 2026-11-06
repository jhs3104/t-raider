package com.traid.news.command.domain

interface ArticleRepository {
    fun existsByExternalKey(k: ExternalKey): Boolean

    fun save(a: Article)
}
