package com.traid.agent.command.domain.vo

import com.traid.agent.command.domain.entity.AgentMessage
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

// ---- 협의 (ADR-0022, 용어집 "협의") ----
// 사건 묶음 하나가 부른 매매 의견을 정해진 단계로 만든다: 초안 → 검토 → 되묻기(코드) → 최종. 왕복은 한 바퀴뿐이다.
// 에이전트 사이에는 enum, 숫자, 시각, ID만 넘긴다. 근거(reasons)는 화면에만 보이고 어떤 프롬프트에도 들어가지 않는다.

/** 협의의 단계. 단계마다 에이전트 메시지 하나를 남긴다. 되묻기는 코드가 하므로 메시지가 아니라 최종의 입력에 사실로 남는다. */
enum class DeliberationStep { DRAFT, REVIEW, FINAL }

/** 의견이 근거로 삼은 입력. `opinion-v3`에서는 다섯 칸을 켜고 끈다(겹칠 수 없다). */
enum class OpinionBasis(
    val wire: String,
) {
    NEWS("news"),
    DISCLOSURE("disclosure"),
    CHART("chart"),
    MOOD("mood"),
    HOLDING("holding"),
}

/** 반박 코드 (용어집). 검토 에이전트가 고르는 정해진 반박 종류이고 자유 글이 아니다. 출력에는 [name]이 그대로 쓰인다. */
enum class ReviewChallenge {
    NONE,

    /** 최근 같은 방향 사건이 이미 반영됐을 수 있음. */
    REPEATED_EVENT,

    /** 분위기가 반대. */
    MOOD_AGAINST,

    /** 이동평균에서 많이 벌어짐, 저항선 가까움. */
    CHART_EXTENDED,

    /** 추세선 이탈. */
    CHART_BROKEN,

    /** 근거가 판정 하나뿐. */
    THIN_EVIDENCE,

    /** 보유 중 손실 확대. */
    HOLDING_RISK,

    /** 같은 기간 호재·악재가 섞임. */
    CONFLICTING_EVENTS,
}

/** 되묻기 (용어집). 검토가 요청하고 코드가 허용 목록 안에서만 실행한다. 출력에는 [name]이 그대로 쓰인다. */
enum class FollowUpRequest {
    /** 그 종목의 최근 72시간 공시 중 아직 공시 판정이 없는 것을 판정한다(LLM 1번). */
    DISCLOSURE_CHECK,

    /** 60일 차트 숫자. */
    LONGER_CHART,

    /** 같은 지수 구성 종목들의 5일 평균 초과수익. */
    SECTOR_MOVE,
}

/** 협의의 매매 의견(`opinion-v3`, 초안과 최종). [reasons]는 표시용이다. */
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

    /** 다음 단계에 넘기는 필드: 행동, 확률, 근거 칸. 글은 넘기지 않는다. */
    fun fields(): Map<String, Any?> = mapOf("action" to action.wire, "probability" to probability, "basis" to basisFlags())

    companion object {
        const val PROMPT_VERSION = "opinion-v3"

        /** 최종 확률은 초안보다 이만큼까지만 오를 수 있다(설득으로 확률이 부풀지 않게, ADR-0022 2절). */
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

        /** 최종 확률이 초안보다 [MAX_FINAL_RISE] 넘게 오르면 버린다. */
        fun finalRiseAllowed(
            draft: BigDecimal,
            final: BigDecimal,
        ): Boolean = final.subtract(draft) <= MAX_FINAL_RISE

        /**
         * 최종이 받아들여지는가 (ADR-0022 2절, 2026-11-25 보강): 확률이 초안보다 0.10 넘게 오르지 않고,
         * 방향(행동)이 바뀌었으면 확률이 초안 이하다. 검토를 거쳐 관망 0.85가 매수 0.95가 되는 식으로 설득이 방향과 확신을 함께 키우지 않게 한다.
         */
        fun finalAllowed(
            draft: DeliberatedOpinion,
            final: DeliberatedOpinion,
        ): Boolean =
            finalRiseAllowed(draft.probability, final.probability) &&
                (final.action == draft.action || final.probability <= draft.probability)
    }
}

/** 검토 (`review-v1`). 반박과 요청만 있고 "사라"고 말할 칸은 없다. [probabilityAdjustment]는 최종이 참고만 한다. */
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

    /** 반박이 있었나(`NONE`이나 빈 목록은 반박 없음). */
    val challenged: Boolean get() = challenges.any { it != ReviewChallenge.NONE }

    /** 반박도 요청도 없으면 최종을 부르지 않고 초안을 그대로 최종으로 삼는다. */
    val copyDraft: Boolean get() = !challenged && requests.isEmpty()

    val label: String get() = if (challenged) LABEL_CHALLENGE else LABEL_NONE

    fun payload(): Map<String, Any?> =
        mapOf(
            "challenges" to challenges.map { it.name },
            "requests" to requests.map { it.name },
            "probabilityAdjustment" to probabilityAdjustment,
            "reasons" to reasons,
        )

    /** 최종에 넘기는 필드: 반박 코드와 조정 제안(ADR-0022 2절 "최종 입력"). 요청은 되묻기 결과로 대신한다. 글은 넘기지 않는다. */
    fun fields(): Map<String, Any?> = mapOf("challenges" to challenges.map { it.name }, "probabilityAdjustment" to probabilityAdjustment)

    /** 검토가 제안한 확률: 초안 + 조정, 0~1로 자른다. 검토 메시지의 probability 열에 남는다. */
    fun suggested(draft: BigDecimal): BigDecimal = draft.add(probabilityAdjustment).max(BigDecimal.ZERO).min(BigDecimal.ONE)

    companion object {
        const val PROMPT_VERSION = "review-v1"
        const val LABEL_NONE = "none"
        const val LABEL_CHALLENGE = "challenge"
        val LABELS = setOf(LABEL_NONE, LABEL_CHALLENGE)
        val MIN_ADJUSTMENT: BigDecimal = BigDecimal("-0.30")
        val MAX_ADJUSTMENT: BigDecimal = BigDecimal("0.10")

        /** 검증을 통과한 값에서 만든다. `NONE`이 다른 반박과 섞였으면 null(스키마 위반으로 버린다). */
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

// ---- 되묻기 결과: 코드가 가져온 사실. 숫자와 enum만 싣는다 ----
enum class FollowUpStatus(
    val wire: String,
) {
    DONE("done"),

    /** 가져올 것이 없었다(예: 판정하지 않은 공시가 없음). */
    NOTHING_FOUND("nothing_found"),

    /** 가져오지 못했다(일봉 부족, 호출 실패). 최종은 그대로 부른다. */
    UNAVAILABLE("unavailable"),
}

/** 60일 차트 숫자. 퍼센트 값은 퍼센트 단위다. */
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
    /** 같은 지수 안의 같은 업종. */
    SECTOR("sector"),

    /** 업종을 모르거나 같은 업종이 없어 같은 지수의 큰 종목들. */
    INDEX("index"),
}

/** 같은 지수 구성 종목들의 5거래일 초과수익(퍼센트). */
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

/**
 * 되묻기 `DISCLOSURE_CHECK`로 판정한 공시 하나(방향, 확률, 종류, 중요도). 판단 보류면 방향과 확률을 싣지 않는다(의견 입력의 공시 사실과 같은 모양).
 * 1단계(그림자)에서는 공시 판정 메시지로 저장하지 않고 최종의 입력에만 남는다: 저장하면 엔진이 쓰는 한 번짜리 의견의 입력과
 * 공시 판정의 다시 할 횟수가 그림자 때문에 바뀐다. 판정한 기사는 [articleId]로 최종의 입력 링크(`ARTICLE`)에 남긴다.
 */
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

/**
 * 되묻기 한 번의 결과 (ADR-0022 2절). 협의당 한 번만 실행하고, 나머지 요청은 [skipped]로 남는다.
 * 공시 판정 결과는 [FollowUpDisclosure](방향, 확률, 종류, 중요도)만 싣는다. 공시 제목이나 근거는 싣지 않는다.
 */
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

    /** 입력 링크로 남길 기사 ID(되묻기에서 판정한 공시). */
    fun articleIds(): List<UUID> = listOfNotNull(disclosure?.articleId)

    companion object {
        /** 허용 목록과 예산(협의당 1번): 요청 순서대로 첫 번째만 실행한다. 요청이 없으면 null. */
        fun plan(requests: List<FollowUpRequest>): Pair<FollowUpRequest, List<FollowUpRequest>>? {
            val allowed = requests.filter { it in FollowUpRequest.entries }.distinct()
            val first = allowed.firstOrNull() ?: return null
            return first to allowed.drop(1)
        }

        fun round2(x: Double): Double = if (x.isFinite()) BigDecimal(x).setScale(2, RoundingMode.HALF_UP).toDouble() else 0.0
    }
}

// ---- 단계마다의 입력: 스냅샷 + 앞 단계의 필드. 자유 글 필드는 없다 ----

/** 검토의 입력: 같은 스냅샷 + 초안의 필드(행동, 확률, 근거 칸). 초안의 글은 넣지 않는다. */
data class ReviewInput(
    val snapshot: OpinionInputSnapshot,
    val draft: DeliberatedOpinion,
) {
    fun toMap(): Map<String, Any?> = snapshot.toMap() + ("draft" to draft.fields())
}

/**
 * 최종의 입력: 스냅샷 + 초안 필드 + 반박 코드와 조정 + 되묻기 결과(ADR-0022 2절). ADR-0021 7절의 "이전 의견을 넣지 않는다"는
 * 같은 협의 안의 초안 필드에 한해 예외다. 다른 협의의 의견은 넣지 않는다.
 */
data class FinalInput(
    val snapshot: OpinionInputSnapshot,
    val draft: DeliberatedOpinion,
    val review: OpinionReview,
    val followUp: FollowUpFacts?,
) {
    fun toMap(): Map<String, Any?> =
        snapshot.toMap() + mapOf("draft" to draft.fields(), "review" to review.fields(), "followUp" to followUp?.toMap())
}

/** 협의 메시지를 만든다. 한 협의의 단계들은 같은 [deliberationId], 같은 부른 묶음, 같은 늦음 기준을 쓴다. */
data class DeliberationContext(
    val deliberationId: UUID,
    val modelId: String,
    val snapshot: OpinionInputSnapshot,
    val triggerClusterId: UUID,
    /** 부른 묶음과 쉬는 시간에 함께 모인 묶음(한 번짜리 의견이 소비한 것). 협의는 소비하지 않고 `CLUSTER`로 가리키기만 한다. */
    val consumedClusterIds: List<UUID>,
    val triggerFirstPublishedAt: Instant,
    val threshold: BigDecimal,
    val lateAfter: Duration,
) {
    /** 스냅샷이 가리키는 묶음·판정·공시 판정·분위기. 협의의 모든 단계가 같은 입력을 본다. */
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
            // 검토가 제안한 확률. 검토는 판단 보류가 없다(매매에 쓰지 않는다).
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

    /** 최종. [copied]면 LLM을 부르지 않고 초안을 그대로 옮긴 것이다(지연 없음). */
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
