package com.traid.insight.command.domain

import java.time.Instant
import java.util.UUID

data class GeopoliticsBriefing(
    val category: GeopoliticsCategory,
    val summary: String,
    val krImpact: ImpactDirection,
    val usImpact: ImpactDirection,
    /** 모델에 실제로 보낸 기사. */
    val sourceArticleIds: List<UUID>,
    val generatedAt: Instant,
    val modelId: String,
    val promptVersion: String,
)
