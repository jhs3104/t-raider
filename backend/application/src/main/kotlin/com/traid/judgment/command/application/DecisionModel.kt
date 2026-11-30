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
    /** 예: "삼성전자(005930)", 이름을 모르면 "005930", 시장 전체면 "국내 시장 전체". */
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

/**
 * 판정 모델 서버의 응답을 받기 전에 실패함(연결 거부, 연결·읽기 타임아웃 같은 I/O 실패).
 * 응답을 받지 못한 호출은 호출 예산에서 빼지 않는다. 메시지에 비밀값을 담지 않는다.
 */
class ModelUnreachableException(
    message: String,
) : RuntimeException(message)
