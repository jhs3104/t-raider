package com.traid.news.infra.persistence

import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "article")
class ArticleEntity(
    @Id
    var id: UUID,
    @Column(name = "source_type")
    var sourceType: String,
    @Column(name = "external_key")
    var externalKey: String,
    var kind: String,
    var title: String,
    var summary: String,
    var url: String,
    var publisher: String?,
    @Column(name = "published_at")
    var publishedAt: Instant,
    @Column(name = "collected_at")
    var collectedAt: Instant,
    var market: String?,
    var language: String,
    var backfill: Boolean,
    @Column(name = "target_priority")
    var targetPriority: String,
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "article_symbol", joinColumns = [JoinColumn(name = "article_id")])
    @Column(name = "symbol")
    var symbols: MutableSet<String> = mutableSetOf(),
)

/** 같은 기사의 다른 출처(ADR-0025). 합쳐진 사본의 외부 키를 기억한다. */
@Entity
@Table(name = "article_alias")
class ArticleAliasEntity(
    @Id
    @Column(name = "external_key")
    var externalKey: String,
    @Column(name = "article_id")
    var articleId: UUID,
    @Column(name = "source_type")
    var sourceType: String,
    var url: String,
    @Column(name = "collected_at")
    var collectedAt: Instant,
)

@Entity
@Table(name = "collection_cursor")
class CollectionCursorEntity(
    @Id
    @Column(name = "source_type")
    var sourceType: String,
    @Column(name = "last_collected_until")
    var lastCollectedUntil: Instant,
)

@Entity
@Table(name = "collection_gap")
class CollectionGapEntity(
    @Id
    var id: UUID,
    @Column(name = "source_type")
    var sourceType: String,
    var query: String?,
    @Column(name = "from_at")
    var fromAt: Instant,
    @Column(name = "to_at")
    var toAt: Instant,
    var reason: String,
    @Column(name = "recorded_at")
    var recordedAt: Instant,
)

@Entity
@Table(name = "operation_state")
class OperationStateEntity(
    @Id
    @Column(name = "state_key")
    var key: String,
    @Column(name = "state_value")
    var value: String,
)
