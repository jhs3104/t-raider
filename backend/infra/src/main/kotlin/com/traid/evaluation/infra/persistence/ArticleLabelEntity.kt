package com.traid.evaluation.infra.persistence

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.io.Serializable
import java.time.Instant
import java.util.UUID

@Embeddable
data class ArticleLabelKey(
    @Column(name = "article_id")
    var articleId: UUID = UUID(0, 0),
    /** 시장 전체 대상은 빈 문자열. */
    @Column(name = "target_symbol")
    var targetSymbol: String = "",
    @Column(name = "target_market")
    var targetMarket: String = "",
) : Serializable

@Entity
@Table(name = "article_label")
class ArticleLabelEntity(
    @EmbeddedId
    var key: ArticleLabelKey,
    var label: String,
    @Column(name = "labeled_at")
    var labeledAt: Instant,
    var note: String?,
    var revision: Int,
)
