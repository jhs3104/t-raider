package com.traid.judgment.infra.fake

import com.traid.judgment.command.application.DecisionModel
import com.traid.judgment.command.application.JudgmentInput
import com.traid.judgment.command.application.ModelAnswer
import com.traid.judgment.command.domain.vo.Verdict
import java.math.BigDecimal

/**
 * fake 프로필용 판정 모델. 모델 ID와 제목 해시로 결정적인 판정을 낸다.
 * 확률은 0.55~0.95라서 기준값(0.6) 아래인 판단 보류가 섞인다.
 */
class FakeDecisionModel(
    override val modelId: String,
    private val withReason: Boolean = false,
) : DecisionModel {
    override val promptVersion: String = "fake-v1"
    override val enabled: Boolean = true

    override fun judge(input: JudgmentInput): ModelAnswer {
        val hash = (modelId + input.title).hashCode()
        val verdict = Verdict.entries[Math.floorMod(hash, Verdict.entries.size)]
        val p = BigDecimal(MIN_PERCENT + Math.floorMod(hash / Verdict.entries.size, SPAN_PERCENT)).movePointLeft(2)
        val other = BigDecimal.ONE.subtract(p).divide(BigDecimal(2))
        return ModelAnswer(
            verdict,
            Verdict.entries.associateWith { if (it == verdict) p else other },
            if (withReason) "제목 기준 가짜 판정: ${verdict.label}" else null,
        )
    }

    private companion object {
        const val MIN_PERCENT = 55
        const val SPAN_PERCENT = 41
    }
}
