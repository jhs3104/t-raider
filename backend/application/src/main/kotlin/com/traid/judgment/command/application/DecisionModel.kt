package com.traid.judgment.command.application

import com.traid.judgment.command.domain.vo.Verdict
import java.math.BigDecimal
import java.time.Instant

enum class InputLanguage { KO, EN }

data class JudgmentInput(
    val title: String,
    val summary: String,
    val publisher: String?,
    val publishedAt: Instant,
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

/** 응답을 받기 전의 실패(연결 거부, 타임아웃 등). 호출 예산에서 빼지 않는다. 메시지에 비밀값을 담지 않는다. */
class ModelUnreachableException(
    message: String,
) : RuntimeException(message)
