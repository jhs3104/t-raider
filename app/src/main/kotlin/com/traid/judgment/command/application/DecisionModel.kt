package com.traid.judgment.command.application

import com.traid.judgment.command.domain.Verdict
import java.math.BigDecimal
import java.time.Instant

enum class InputLanguage { KO, EN }

data class JudgmentInput(
    val title: String,
    val summary: String,
    val publisher: String?,
    val publishedAt: Instant,
    /** 예: "005930" 또는 "국내 시장 전체". */
    val targetLabel: String,
    val language: InputLanguage,
)

data class ModelAnswer(
    val verdict: Verdict,
    val probabilities: Map<Verdict, BigDecimal>,
    val reason: String?,
)

interface DecisionModel {
    val modelId: String
    val promptVersion: String
    val enabled: Boolean

    fun judge(input: JudgmentInput): ModelAnswer
}
