package com.traid.news.command.domain.repository

import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.entity.ArticleAlias
import com.traid.news.command.domain.service.SameArticleService
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.SameArticleKey
import java.util.UUID

/** 기사 애그리거트의 저장소. 같은 기사의 다른 출처(ArticleAlias)는 기사에 딸린 것이라 기사 단위로 저장한다. */
interface ArticleRepository {
    /** 주어진 키 가운데 이미 저장된 것. 기사 줄의 키와 같은 기사의 다른 출처의 키를 모두 본다. */
    fun existingKeys(keys: Collection<ExternalKey>): Set<ExternalKey>

    /**
     * 새 기사와 그 다른 출처를 한 번에 저장한다(한 트랜잭션). 기사 저장이 실패하면 다른 출처도 남지 않는다.
     * 다른 출처 가운데 키가 이미 있는 것은 넣지 않고 건너뛴다. 넣은 다른 출처 수를 돌려준다.
     */
    fun save(
        a: Article,
        aliases: List<ArticleAlias> = emptyList(),
    ): Int

    /**
     * 이미 저장된 기사에 다른 출처를 더한다(한 트랜잭션). 기사 줄은 바꾸지 않는다.
     * 키가 이미 있는 것은 넣지 않고 건너뛴다. 넣은 수를 돌려준다.
     */
    fun attachAliases(
        articleId: UUID,
        aliases: List<ArticleAlias>,
    ): Int

    /** 키가 맞는 저장된 뉴스 줄(같은 기사 후보) 전부. 붙일 기사는 [SameArticleService.pickStored]가 고른다. */
    fun findSameArticleCandidates(keys: Collection<SameArticleKey>): List<StoredSameArticle>
}
