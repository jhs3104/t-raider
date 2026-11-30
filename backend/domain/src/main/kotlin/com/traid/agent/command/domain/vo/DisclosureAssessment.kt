package com.traid.agent.command.domain.vo

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** 공시 판정의 영향. 판정의 호재/악재/중립과 같은 뜻이지만 agent가 자기 것으로 둔다. */
enum class Impact(
    val wire: String,
) {
    POSITIVE("positive"),
    NEGATIVE("negative"),
    NEUTRAL("neutral"),
    ;

    companion object {
        fun fromWire(s: String?): Impact? = entries.firstOrNull { it.wire == s }
    }
}

enum class DisclosureCategory(
    val wire: String,
) {
    EARNINGS("earnings"),
    GUIDANCE("guidance"),
    CAPITAL_RAISE("capital_raise"),
    BUYBACK_DIVIDEND("buyback_dividend"),
    M_AND_A("m_and_a"),
    CONTRACT("contract"),
    LITIGATION_REGULATORY("litigation_regulatory"),
    MANAGEMENT_CHANGE("management_change"),
    OWNERSHIP_CHANGE("ownership_change"),
    ROUTINE("routine"),
    OTHER("other"),
    ;

    companion object {
        fun fromWire(s: String?): DisclosureCategory? = entries.firstOrNull { it.wire == s }
    }
}

enum class Materiality(
    val wire: String,
) {
    HIGH("high"),
    MEDIUM("medium"),
    LOW("low"),
    ;

    companion object {
        fun fromWire(s: String?): Materiality? = entries.firstOrNull { it.wire == s }
    }
}

/** 공시 판정 (`disclosure-v1`, 용어집). 기사 판정과 따로 저장하고 채점한다. [reasons]는 화면 표시용이다. */
data class DisclosureAssessment(
    val impact: Impact,
    val probability: BigDecimal,
    val category: DisclosureCategory,
    val materiality: Materiality,
    val reasons: List<String>,
) {
    fun payload(): Map<String, Any?> =
        mapOf(
            "impact" to impact.wire,
            "probability" to probability,
            "category" to category.wire,
            "materiality" to materiality.wire,
            "reasons" to reasons,
        )

    companion object {
        const val PROMPT_VERSION = "disclosure-v1"

        /** 검증을 통과한 값에서 만든다. 검증을 거치지 않은 값은 받지 않는다. */
        fun from(valid: Validation.Valid): DisclosureAssessment {
            val v = valid.values
            return DisclosureAssessment(
                Impact.fromWire(v["impact"] as String)!!,
                v["probability"] as BigDecimal,
                DisclosureCategory.fromWire(v["category"] as String)!!,
                Materiality.fromWire(v["materiality"] as String)!!,
                (v["reasons"] as List<*>).map { it as String },
            )
        }

        /** 저장된 payload를 다시 읽는다. 모양이 다르면 null. */
        fun fromPayload(p: Map<String, Any?>): DisclosureAssessment? {
            val impact = Impact.fromWire(p["impact"] as? String) ?: return null
            val probability = (p["probability"] as? Number)?.let { BigDecimal(it.toString()) } ?: return null
            val category = DisclosureCategory.fromWire(p["category"] as? String) ?: return null
            val materiality = Materiality.fromWire(p["materiality"] as? String) ?: return null
            val reasons = (p["reasons"] as? List<*>)?.mapNotNull { it as? String }.orEmpty()
            return DisclosureAssessment(impact, probability, category, materiality, reasons)
        }

        /**
         * 메시지를 만든다. 늦음: 묶음 첫 기사 발행 뒤 [lateAfter]가 지나 저장. 입력 링크: 대상 기사와 그 묶음.
         */
        fun message(
            id: UUID,
            assessment: DisclosureAssessment,
            modelId: String,
            market: Market,
            symbol: Symbol,
            subjectArticleId: UUID,
            clusterId: UUID,
            firstPublishedAt: Instant,
            threshold: BigDecimal,
            lateAfter: Duration,
            inputSnapshot: Map<String, Any?>,
            latencyMs: Int?,
            createdAt: Instant,
        ): AgentMessage {
            val p = AgentMessage.scaled(assessment.probability)
            return AgentMessage(
                id = id,
                agent = AgentKind.DISCLOSURE,
                modelId = modelId,
                promptVersion = PROMPT_VERSION,
                ruleVersion = null,
                market = market,
                symbol = symbol,
                sessionDate = null,
                subjectArticleId = subjectArticleId,
                triggerClusterId = null,
                label = assessment.impact.wire,
                probability = p,
                threshold = threshold,
                withheld = AgentMessage.withheld(p, threshold),
                late = Duration.between(firstPublishedAt, createdAt) > lateAfter,
                payload = assessment.payload(),
                inputSnapshot = inputSnapshot,
                triggerKind = TriggerKind.EVENT,
                latencyMs = latencyMs,
                createdAt = createdAt,
                inputs =
                    listOf(
                        AgentMessageInput.of(InputKind.ARTICLE, subjectArticleId),
                        AgentMessageInput.of(InputKind.CLUSTER, clusterId),
                    ),
            )
        }
    }
}
