package com.traid.judgment.infra.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** 판정 행은 넣은 뒤 고치지 않는다. 모든 열이 updatable=false이고 저장은 persist(INSERT)만 한다. */
@Entity
@Table(name = "judgment")
class JudgmentEntity(
    @Id
    var id: UUID,
    @Column(name = "article_id", updatable = false)
    var articleId: UUID,
    /** 시장 전체 판정은 빈 문자열. */
    @Column(name = "target_symbol", updatable = false)
    var targetSymbol: String,
    @Column(name = "target_market", updatable = false)
    var targetMarket: String,
    @Column(name = "model_id", updatable = false)
    var modelId: String,
    @Column(name = "prompt_version", updatable = false)
    var promptVersion: String,
    @Column(updatable = false)
    var verdict: String,
    @Column(updatable = false)
    var probability: BigDecimal,
    @Column(name = "prob_positive", updatable = false)
    var probPositive: BigDecimal?,
    @Column(name = "prob_negative", updatable = false)
    var probNegative: BigDecimal?,
    @Column(name = "prob_neutral", updatable = false)
    var probNeutral: BigDecimal?,
    @Column(updatable = false)
    var reason: String?,
    @Column(name = "published_at", updatable = false)
    var publishedAt: Instant,
    @Column(name = "judged_at", updatable = false)
    var judgedAt: Instant,
    @Column(updatable = false)
    var late: Boolean,
    @Column(updatable = false)
    var backfill: Boolean,
    /** 판정할 때 적용한 기준값과 판단 보류 여부. 옛 행은 null이다. 둘은 함께 있거나 함께 없다(DB CHECK). */
    @Column(updatable = false)
    var threshold: BigDecimal? = null,
    @Column(updatable = false)
    var withheld: Boolean? = null,
)
