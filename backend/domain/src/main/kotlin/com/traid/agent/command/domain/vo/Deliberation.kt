package com.traid.agent.command.domain.vo

import com.traid.agent.command.domain.entity.AgentMessage
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

// 협의(ADR-0022): 초안 → 검토 → 되묻기(코드) → 최종. 왕복은 한 바퀴뿐이다.
// 에이전트 사이에는 enum, 숫자, 시각, ID만 넘긴다. 근거(reasons)는 어떤 프롬프트에도 들어가지 않는다.

enum class DeliberationStep { DRAFT, REVIEW, FINAL }

enum class OpinionBasis(
    val wire: String,
) {
    NEWS("news"),
    DISCLOSURE("disclosure"),
    CHART("chart"),
    MOOD("mood"),
    HOLDING("holding"),
}

/** 정해진 반박 종류이고 자유 글이 아니다. 출력에는 name이 그대로 쓰인다. */
enum class ReviewChallenge {
    NONE,

    REPEATED_EVENT,

    MOOD_AGAINST,

    CHART_EXTENDED,

    CHART_BROKEN,

    THIN_EVIDENCE,

    HOLDING_RISK,

    CONFLICTING_EVENTS,
}

/** 검토가 요청하고 코드가 허용 목록 안에서만 실행한다. 출력에는 name이 그대로 쓰인다. */
enum class FollowUpRequest {
    DISCLOSURE_CHECK,

    LONGER_CHART,

    SECTOR_MOVE,
}

data class DeliberatedOpinion(
    val action: OpinionAction,
    val probability: BigDecimal,
    val basis: Set<OpinionBasis>,
    val reasons: List<String>,
) {
    init {
        require(basis.size in 1..3) { "basis" }
    }

    fun basisFlags(): Map<String, Any?> = OpinionBasis.entries.associate { it.wire to (it in basis) }

    fun payload(): Map<String, Any?> =
        mapOf(
            "action" to action.wire,
            "probability" to probability,
            "basis" to basisFlags(),
            "reasons" to reasons,
        )

    /** 글은 넘기지 않는다. */
    fun fields(): Map<String, Any?> = mapOf("action" to action.wire, "probability" to probability, "basis" to basisFlags())

    companion object {
        const val PROMPT_VERSION = "opinion-v3"

        /** 설득으로 확률이 부풀지 않게 둔 상한(ADR-0022 2절). */
        val MAX_FINAL_RISE: BigDecimal = BigDecimal("0.10")

        fun from(valid: Validation.Valid): DeliberatedOpinion {
            val v = valid.values
            val flags = v["basis"] as Map<*, *>
            return DeliberatedOpinion(
                OpinionAction.fromWire(v["action"] as String)!!,
                v["probability"] as BigDecimal,
                OpinionBasis.entries.filter { flags[it.wire] == true }.toSet(),
                (v["reasons"] as List<*>).map { it as String },
            )
        }

        fun finalRiseAllowed(
            draft: BigDecimal,
            final: BigDecimal,
        ): Boolean = final.subtract(draft) <= MAX_FINAL_RISE

        /** ADR-0022 2절(2026-11-25 보강). 설득이 방향과 확신을 함께 키우지 않게, 방향이 바뀌면 확률이 초안 이하여야 한다. */
        fun finalAllowed(
            draft: DeliberatedOpinion,
            final: DeliberatedOpinion,
        ): Boolean =
            finalRiseAllowed(draft.probability, final.probability) &&
                (final.action == draft.action || final.probability <= draft.probability)
    }
}

/** 검토(review-v1)에는 사라고 말할 칸이 없다. probabilityAdjustment는 최종이 참고만 한다. */
data class OpinionReview(
    val challenges: List<ReviewChallenge>,
    val requests: List<FollowUpRequest>,
    val probabilityAdjustment: BigDecimal,
    val reasons: List<String>,
) {
    init {
        require(probabilityAdjustment in MIN_ADJUSTMENT..MAX_ADJUSTMENT) { "adjustment" }
        require(ReviewChallenge.NONE !in challenges || challenges.size == 1) { "NONE stands alone" }
    }

    val challenged: Boolean get() = challenges.any { it != ReviewChallenge.NONE }

    val copyDraft: Boolean get() = !challenged && requests.isEmpty()

    val label: String get() = if (challenged) LABEL_CHALLENGE else LABEL_NONE

    fun payload(): Map<String, Any?> =
        mapOf(
            "challenges" to challenges.map { it.name },
            "requests" to requests.map { it.name },
            "probabilityAdjustment" to probabilityAdjustment,
            "reasons" to reasons,
        )

    /** ADR-0022 2절 "최종 입력". 글은 넘기지 않는다. */
    fun fields(): Map<String, Any?> = mapOf("challenges" to challenges.map { it.name }, "probabilityAdjustment" to probabilityAdjustment)

    fun suggested(draft: BigDecimal): BigDecimal = draft.add(probabilityAdjustment).max(BigDecimal.ZERO).min(BigDecimal.ONE)

    companion object {
        const val PROMPT_VERSION = "review-v1"
        const val LABEL_NONE = "none"
        const val LABEL_CHALLENGE = "challenge"
        val LABELS = setOf(LABEL_NONE, LABEL_CHALLENGE)
        val MIN_ADJUSTMENT: BigDecimal = BigDecimal("-0.30")
        val MAX_ADJUSTMENT: BigDecimal = BigDecimal("0.10")

        /** NONE이 다른 반박과 섞였으면 null이다(스키마 위반으로 버린다). */
        fun from(valid: Validation.Valid): OpinionReview? {
            val v = valid.values
            val challenges = (v["challenges"] as List<*>).map { ReviewChallenge.valueOf(it as String) }
            if (ReviewChallenge.NONE in challenges && challenges.size > 1) return null
            return OpinionReview(
                challenges,
                (v["requests"] as List<*>).map { FollowUpRequest.valueOf(it as String) },
                v["probabilityAdjustment"] as BigDecimal,
                (v["reasons"] as List<*>).map { it as String },
            )
        }
    }
}

// 되묻기 결과는 코드가 가져온 사실이다. 숫자와 enum만 싣는다.
enum class FollowUpStatus(
    val wire: String,
) {
    DONE("done"),

    NOTHING_FOUND("nothing_found"),

    UNAVAILABLE("unavailable"),
}

/** 퍼센트 값은 퍼센트 단위다. */
data class LongerChartFacts(
    val asOfBar: LocalDate,
    val bars: Int,
    val return60dPct: Double,
    val smaGapPct60: Double,
    val fromHigh60Pct: Double,
    val fromLow60Pct: Double,
) {
    fun toMap(): Map<String, Any?> =
        mapOf(
            "asOfBar" to asOfBar,
            "bars" to bars,
            "return60dPct" to return60dPct,
            "smaGapPct60" to smaGapPct60,
            "fromHigh60Pct" to fromHigh60Pct,
            "fromLow60Pct" to fromLow60Pct,
        )
}

enum class SectorScope(
    val wire: String,
) {
    SECTOR("sector"),

    INDEX("index"),
}

data class SectorMoveFacts(
    val scope: SectorScope,
    val peers: Int,
    val peerMeanExcess5dPct: Double,
    val symbolExcess5dPct: Double?,
) {
    fun toMap(): Map<String, Any?> =
        mapOf(
            "scope" to scope.wire,
            "peers" to peers,
            "peerMeanExcess5dPct" to peerMeanExcess5dPct,
            "symbolExcess5dPct" to symbolExcess5dPct,
        )
}

/** 판단 보류면 방향과 확률을 싣지 않는다. 1단계(그림자)에서는 공시 판정 메시지로 저장하지 않는다. 저장하면 한 번짜리 의견의 입력과 공시 판정의 다시 할 횟수가 그림자 때문에 바뀐다. */
data class FollowUpDisclosure(
    val articleId: UUID,
    val impact: Impact?,
    val probability: Double?,
    val category: DisclosureCategory,
    val materiality: Materiality,
    val withheld: Boolean,
) {
    fun toMap(): Map<String, Any?> =
        if (withheld) {
            mapOf("withheld" to true, "category" to category.wire, "materiality" to materiality.wire)
        } else {
            mapOf("impact" to impact?.wire, "probability" to probability, "category" to category.wire, "materiality" to materiality.wire)
        }
}

/** 협의당 한 번만 실행한다(ADR-0022 2절). 공시 제목이나 근거는 싣지 않는다. */
data class FollowUpFacts(
    val request: FollowUpRequest,
    val status: FollowUpStatus,
    val skipped: List<FollowUpRequest> = emptyList(),
    val disclosure: FollowUpDisclosure? = null,
    val chart60: LongerChartFacts? = null,
    val sector: SectorMoveFacts? = null,
) {
    fun toMap(): Map<String, Any?> =
        buildMap {
            put("request", request.name)
            put("status", status.wire)
            put("skipped", skipped.map { it.name })
            when (request) {
                FollowUpRequest.DISCLOSURE_CHECK -> put("disclosure", disclosure?.toMap())
                FollowUpRequest.LONGER_CHART -> put("chart60", chart60?.toMap())
                FollowUpRequest.SECTOR_MOVE -> put("sector", sector?.toMap())
            }
        }

    fun articleIds(): List<UUID> = listOfNotNull(disclosure?.articleId)

    companion object {
        fun plan(requests: List<FollowUpRequest>): Pair<FollowUpRequest, List<FollowUpRequest>>? {
            val allowed = requests.filter { it in FollowUpRequest.entries }.distinct()
            val first = allowed.firstOrNull() ?: return null
            return first to allowed.drop(1)
        }

        fun round2(x: Double): Double = if (x.isFinite()) BigDecimal(x).setScale(2, RoundingMode.HALF_UP).toDouble() else 0.0
    }
}

// 단계마다의 입력에 자유 글 필드는 없다.

data class ReviewInput(
    val snapshot: OpinionInputSnapshot,
    val draft: DeliberatedOpinion,
) {
    fun toMap(): Map<String, Any?> = snapshot.toMap() + ("draft" to draft.fields())
}

/** ADR-0021 7절의 "이전 의견을 넣지 않는다"는 같은 협의 안의 초안 필드에 한해 예외다(ADR-0022 2절). 다른 협의의 의견은 넣지 않는다. */
data class FinalInput(
    val snapshot: OpinionInputSnapshot,
    val draft: DeliberatedOpinion,
    val review: OpinionReview,
    val followUp: FollowUpFacts?,
) {
    fun toMap(): Map<String, Any?> =
        snapshot.toMap() + mapOf("draft" to draft.fields(), "review" to review.fields(), "followUp" to followUp?.toMap())
}

data class DeliberationContext(
    val deliberationId: UUID,
    val modelId: String,
    val snapshot: OpinionInputSnapshot,
    val triggerClusterId: UUID,
    /** 협의는 이 묶음들을 소비하지 않고 CLUSTER로 가리키기만 한다. */
    val consumedClusterIds: List<UUID>,
    val triggerFirstPublishedAt: Instant,
    val threshold: BigDecimal,
    val lateAfter: Duration,
) {
    fun snapshotLinks(): List<AgentMessageInput> =
        ((listOf(triggerClusterId) + consumedClusterIds + snapshot.events.map { it.clusterId }).distinct())
            .map { AgentMessageInput.of(InputKind.CLUSTER, it) } +
            snapshot.judgmentIds().map { AgentMessageInput.of(InputKind.JUDGMENT, it) } +
            snapshot.messageIds().map { AgentMessageInput.of(InputKind.MESSAGE, it) }

    private fun late(createdAt: Instant) = Duration.between(triggerFirstPublishedAt, createdAt) > lateAfter

    fun draft(
        id: UUID,
        opinion: DeliberatedOpinion,
        latencyMs: Int?,
        createdAt: Instant,
    ): AgentMessage = opinionMessage(id, DeliberationStep.DRAFT, opinion, snapshot.toMap(), snapshotLinks(), false, latencyMs, createdAt)

    fun review(
        id: UUID,
        draftMessageId: UUID,
        draft: DeliberatedOpinion,
        review: OpinionReview,
        latencyMs: Int?,
        createdAt: Instant,
    ): AgentMessage =
        AgentMessage(
            id = id,
            agent = AgentKind.OPINION_REVIEW,
            modelId = modelId,
            promptVersion = OpinionReview.PROMPT_VERSION,
            ruleVersion = null,
            market = snapshot.market,
            symbol = snapshot.symbol,
            sessionDate = null,
            subjectArticleId = null,
            triggerClusterId = triggerClusterId,
            label = review.label,
            // 검토는 판단 보류가 없다(매매에 쓰지 않는다).
            probability = AgentMessage.scaled(review.suggested(draft.probability)),
            threshold = threshold,
            withheld = false,
            late = late(createdAt),
            payload = review.payload(),
            inputSnapshot = ReviewInput(snapshot, draft).toMap(),
            triggerKind = TriggerKind.EVENT,
            latencyMs = latencyMs,
            createdAt = createdAt,
            inputs = (snapshotLinks() + AgentMessageInput.of(InputKind.REPLY_TO, draftMessageId)).distinct(),
            deliberationId = deliberationId,
            step = DeliberationStep.REVIEW,
        )

    fun final(
        id: UUID,
        reviewMessageId: UUID,
        opinion: DeliberatedOpinion,
        input: FinalInput,
        copied: Boolean,
        latencyMs: Int?,
        createdAt: Instant,
    ): AgentMessage {
        // 불변식(ADR-0022 2절): 최종은 초안보다 0.10 넘게 오르지 않고, 옮긴 최종은 초안과 같다.
        require(DeliberatedOpinion.finalAllowed(input.draft, opinion)) { "final probability rose too much or flipped above the draft" }
        require(!copied || opinion == input.draft) { "a copied final must equal the draft" }
        val links =
            snapshotLinks() +
                AgentMessageInput.of(InputKind.REPLY_TO, reviewMessageId) +
                input.followUp
                    ?.articleIds()
                    .orEmpty()
                    .map { AgentMessageInput.of(InputKind.ARTICLE, it) }
        return opinionMessage(id, DeliberationStep.FINAL, opinion, input.toMap(), links, copied, if (copied) null else latencyMs, createdAt)
    }

    private fun opinionMessage(
        id: UUID,
        step: DeliberationStep,
        opinion: DeliberatedOpinion,
        inputSnapshot: Map<String, Any?>,
        links: List<AgentMessageInput>,
        copied: Boolean,
        latencyMs: Int?,
        createdAt: Instant,
    ): AgentMessage {
        val p = AgentMessage.scaled(opinion.probability)
        return AgentMessage(
            id = id,
            agent = AgentKind.TRADE_OPINION,
            modelId = modelId,
            promptVersion = DeliberatedOpinion.PROMPT_VERSION,
            ruleVersion = null,
            market = snapshot.market,
            symbol = snapshot.symbol,
            sessionDate = null,
            subjectArticleId = null,
            triggerClusterId = triggerClusterId,
            label = opinion.action.wire,
            probability = p,
            threshold = threshold,
            withheld = AgentMessage.withheld(p, threshold),
            late = late(createdAt),
            payload = opinion.payload(),
            inputSnapshot = inputSnapshot,
            triggerKind = TriggerKind.EVENT,
            latencyMs = latencyMs,
            createdAt = createdAt,
            inputs = links.distinct(),
            deliberationId = deliberationId,
            step = step,
            copiedFromDraft = copied,
        )
    }
}
