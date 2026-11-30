package com.traid.judgment.infra.fake

import com.traid.judgment.command.application.DecisionModel
import com.traid.judgment.command.application.JudgmentInput
import com.traid.judgment.command.application.ModelAnswer
import com.traid.judgment.command.domain.vo.Verdict
import java.math.BigDecimal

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
