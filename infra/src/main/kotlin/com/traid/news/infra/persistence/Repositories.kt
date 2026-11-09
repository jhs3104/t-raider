package com.traid.news.infra.persistence

import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.time.Instant
import java.util.UUID

interface ArticleJpaRepository : JpaRepository<ArticleEntity, UUID> {
    @Query("select a.externalKey from ArticleEntity a where a.externalKey in :keys")
    fun findExistingKeys(keys: Collection<String>): List<String>

    @Query("select a from ArticleEntity a where a.publishedAt >= :since and a.sourceType <> 'NAVER_NEWS' order by a.publishedAt desc")
    fun findSince(
        since: Instant,
        pageable: Pageable,
    ): List<ArticleEntity>
}

interface CollectionCursorJpaRepository : JpaRepository<CollectionCursorEntity, String>

interface CollectionGapJpaRepository : JpaRepository<CollectionGapEntity, UUID> {
    fun findAllByOrderByRecordedAtDesc(page: org.springframework.data.domain.Pageable): List<CollectionGapEntity>
}

interface OperationStateJpaRepository : JpaRepository<OperationStateEntity, String>
