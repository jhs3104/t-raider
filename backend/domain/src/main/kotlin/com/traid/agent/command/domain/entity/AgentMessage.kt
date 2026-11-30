package com.traid.agent.command.domain.entity

import com.traid.agent.command.domain.vo.AgentKind
import com.traid.agent.command.domain.vo.AgentMessageInput
import com.traid.agent.command.domain.vo.DeliberationStep
import com.traid.agent.command.domain.vo.Impact
import com.traid.agent.command.domain.vo.InputKind
import com.traid.agent.command.domain.vo.MoodState
import com.traid.agent.command.domain.vo.OpinionAction
import com.traid.agent.command.domain.vo.OpinionReview
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.TriggerKind
import com.traid.common.CanonicalJson
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.sha256Hex
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 에이전트 메시지(ADR-0021 3절). 넣기만 하고 고치지 않는다. 다시 판단하면 새 메시지다. reasons는 화면 표시용이고 어떤 프롬프트에도 들어가지 않는다. */
data class AgentMessage(
    val id: UUID,
    val agent: AgentKind,
    val modelId: String,
    val promptVersion: String,
    val ruleVersion: String?,
    val market: Market,
    val symbol: Symbol?,
    val sessionDate: LocalDate?,
    val subjectArticleId: UUID?,
    val triggerClusterId: UUID?,
    val label: String,
    val probability: BigDecimal,
    val threshold: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val payload: Map<String, Any?>,
    val inputSnapshot: Map<String, Any?>,
    val triggerKind: TriggerKind,
    val latencyMs: Int?,
    val createdAt: Instant,
    val inputs: List<AgentMessageInput>,
    val deliberationId: UUID? = null,
    val step: DeliberationStep? = null,
    val copiedFromDraft: Boolean = false,
) {
    init {
        require(modelId.isNotBlank() && modelId.length <= 100) { "modelId" }
        require(promptVersion.isNotBlank()) { "promptVersion" }
        require(probability >= BigDecimal.ZERO && probability <= BigDecimal.ONE) { "probability" }
        require(inputs.isNotEmpty()) { "a message must have input links" }
        when (agent) {
            AgentKind.DISCLOSURE -> {
                require(subjectArticleId != null && symbol != null) { "disclosure needs a subject article and a symbol" }
                require(label in Impact.entries.map { it.wire }) { "disclosure label" }
                require(step == null && deliberationId == null) { "a disclosure assessment is not a deliberation step" }
            }
            AgentKind.MARKET_MOOD -> {
                require(sessionDate != null && ruleVersion != null && symbol == null) { "mood needs a session date and a rule version" }
                require(label in MoodState.entries.map { it.wire }) { "mood label" }
                if (label == MoodState.UNKNOWN.wire) require(probability.signum() == 0 && withheld) { "unknown mood is withheld with 0" }
                require(step == null && deliberationId == null) { "a mood is not a deliberation step" }
            }
            AgentKind.TRADE_OPINION -> {
                require(triggerClusterId != null && symbol != null) { "opinion needs a trigger cluster and a symbol" }
                require(label in OpinionAction.entries.map { it.wire }) { "opinion label" }
                if (step == null) {
                    require(inputs.any { it.kind == InputKind.TRIGGER_CLUSTER && it.ref == triggerClusterId.toString() }) {
                        "opinion must consume its trigger cluster"
                    }
                } else {
                    require(step == DeliberationStep.DRAFT || step == DeliberationStep.FINAL) { "opinion step is DRAFT or FINAL" }
                }
            }
            AgentKind.OPINION_REVIEW -> {
                require(triggerClusterId != null && symbol != null) { "review needs a trigger cluster and a symbol" }
                require(step == DeliberationStep.REVIEW) { "review step" }
                require(label in OpinionReview.LABELS) { "review label" }
            }
        }
        if (step == null) {
            require(deliberationId == null && !copiedFromDraft) { "only deliberation steps carry a deliberation" }
        } else {
            require(deliberationId != null) { "a deliberation step needs its deliberation" }
            // 1단계(그림자): 협의는 묶음을 소비하지 않는다(ADR-0022 8절).
            require(inputs.none { it.kind == InputKind.TRIGGER_CLUSTER }) { "a deliberation step does not consume clusters" }
            require(inputs.any { it.kind == InputKind.CLUSTER && it.ref == triggerClusterId.toString() }) {
                "a deliberation step links its trigger cluster"
            }
            if (step != DeliberationStep.DRAFT) require(inputs.any { it.kind == InputKind.REPLY_TO }) { "review and final reply to a step" }
            require(!copiedFromDraft || step == DeliberationStep.FINAL) { "only a final can be copied from the draft" }
        }
    }

    val inputHash: String get() = sha256Hex(CanonicalJson.write(inputSnapshot))

    companion object {
        private const val PROBABILITY_SCALE = 8

        fun scaled(p: BigDecimal): BigDecimal = p.setScale(PROBABILITY_SCALE, RoundingMode.HALF_UP)

        fun withheld(
            probability: BigDecimal,
            threshold: BigDecimal,
        ): Boolean = probability < threshold
    }
}

/** 운영 기록(90일 보관)이라 불변 규칙 밖이다. */
data class AgentRejection(
    val id: UUID,
    val agent: AgentKind,
    val modelId: String,
    val promptVersion: String,
    val market: Market,
    val symbol: Symbol?,
    /** 분위기는 `<시장>@<매매일>` 형식이다. */
    val triggerRef: String,
    val inputHash: String?,
    val reason: RejectionReason,
    val rawExcerpt: String?,
    val createdAt: Instant,
) {
    companion object {
        const val EXCERPT_MAX = 500

        fun excerpt(raw: String?): String? = raw?.let { if (it.length <= EXCERPT_MAX) it else it.substring(0, EXCERPT_MAX) }
    }
}
