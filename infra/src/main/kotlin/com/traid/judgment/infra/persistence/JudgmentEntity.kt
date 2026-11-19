package com.traid.judgment.infra.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "judgment")
class JudgmentEntity(
    @Id
    var id: UUID,
    @Column(name = "article_id")
    var articleId: UUID,
    /** 시장 전체 판정은 빈 문자열. */
    @Column(name = "target_symbol")
    var targetSymbol: String,
    @Column(name = "target_market")
    var targetMarket: String,
    @Column(name = "model_id")
    var modelId: String,
    @Column(name = "prompt_version")
    var promptVersion: String,
    var verdict: String,
    var probability: BigDecimal,
    @Column(name = "prob_positive")
    var probPositive: BigDecimal?,
    @Column(name = "prob_negative")
    var probNegative: BigDecimal?,
    @Column(name = "prob_neutral")
    var probNeutral: BigDecimal?,
    var reason: String?,
    @Column(name = "published_at")
    var publishedAt: Instant,
    @Column(name = "judged_at")
    var judgedAt: Instant,
    var late: Boolean,
    var backfill: Boolean,
    /** 판정할 때 적용한 기준값과 판단 보류 여부. 옛 행은 null이다. */
    var threshold: BigDecimal? = null,
    var withheld: Boolean? = null,
)
