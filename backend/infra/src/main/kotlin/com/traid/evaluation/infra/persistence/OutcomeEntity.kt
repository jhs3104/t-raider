package com.traid.evaluation.infra.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Entity
@Table(name = "outcome")
class OutcomeEntity(
    @Id
    @Column(name = "judgment_id")
    var judgmentId: UUID,
    @Column(name = "model_id")
    var modelId: String,
    var market: String,
    var probability: BigDecimal,
    var withheld: Boolean,
    var late: Boolean,
    @Column(name = "reference_day")
    var referenceDay: LocalDate,
    @Column(name = "reference_price")
    var referencePrice: BigDecimal,
    @Column(name = "return_1d")
    var return1d: BigDecimal?,
    @Column(name = "return_5d")
    var return5d: BigDecimal?,
    @Column(name = "excess_1d")
    var excess1d: BigDecimal?,
    @Column(name = "excess_5d")
    var excess5d: BigDecimal?,
    @Column(name = "hit_1d")
    var hit1d: Boolean?,
    @Column(name = "hit_5d")
    var hit5d: Boolean?,
    @Column(name = "evaluated_at")
    var evaluatedAt: Instant,
    var actionable: Boolean? = null,
)
