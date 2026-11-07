package com.traid.news.command.domain

interface ArticleRepository {
    /** 주어진 키 가운데 이미 저장된 것. */
    fun existingKeys(keys: Collection<ExternalKey>): Set<ExternalKey>

    fun save(a: Article)
}
