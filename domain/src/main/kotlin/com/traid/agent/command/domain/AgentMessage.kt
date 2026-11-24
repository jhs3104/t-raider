package com.traid.agent.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.sha256Hex
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * agent 컨텍스트가 갖는 메시지 종류 (ADR-0021, 용어집 "에이전트"). `agent_message.agent`의 CHECK와 같다.
 * [OPINION_REVIEW]는 협의의 검토 에이전트다(ADR-0022). 반박과 되묻기 요청만 내고 사라고 말할 칸이 없다.
 */
enum class AgentKind { DISCLOSURE, MARKET_MOOD, TRADE_OPINION, OPINION_REVIEW }

/** 무엇이 이 메시지를 불렀나. */
enum class TriggerKind { EVENT, SCHEDULE, CATCH_UP }

/** 입력 링크의 종류. 링크는 ID로만 가리킨다(정해진 필드만 넘긴다). [REPLY_TO]는 협의에서 이 단계가 답한 이전 단계 메시지다(ADR-0022). */
enum class InputKind { ARTICLE, JUDGMENT, CLUSTER, TRIGGER_CLUSTER, MESSAGE, INDICATOR, REPLY_TO }

/** 입력 링크 한 줄. 지표는 `<indicator_id>@<observed_at ISO>`, 나머지는 UUID 문자열이다. */
data class AgentMessageInput(
    val kind: InputKind,
    val ref: String,
) {
    init {
        require(ref.isNotBlank() && ref.length <= 120) { "input ref" }
    }

    companion object {
        fun indicator(
            id: String,
            observedAt: Instant,
        ) = AgentMessageInput(InputKind.INDICATOR, "$id@$observedAt")

        fun of(
            kind: InputKind,
            id: UUID,
        ) = AgentMessageInput(kind, id.toString())
    }
}

/**
 * 에이전트 메시지 한 건 (ADR-0021 3절). 넣기만 하고 고치지 않는다. 다시 판단하면 새 메시지다.
 * [payload]는 검증을 통과한 고정 출력 전체(분위기는 코드가 만든 저장 형식)이고, [inputSnapshot]은 모델에 실제로 준 입력이다(정해진 필드만).
 * [reasons][payload]의 `reasons`는 화면 표시용 자유 글이고 어떤 프롬프트에도 들어가지 않는다.
 */
data class AgentMessage(
    val id: UUID,
    val agent: AgentKind,
    val modelId: String,
    val promptVersion: String,
    val ruleVersion: String?,
    val market: Market,
    /** 시장 전체(분위기)는 null. */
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
    /** 협의 하나(ADR-0022). 한 번짜리 의견과 다른 에이전트는 null. */
    val deliberationId: UUID? = null,
    /** 협의의 단계. 초안·최종은 [AgentKind.TRADE_OPINION], 검토는 [AgentKind.OPINION_REVIEW]. 나머지는 null. */
    val step: DeliberationStep? = null,
    /** 검토가 반박도 요청도 내지 않아 초안을 그대로 최종으로 삼았다(최종만). */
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
            // 1단계(그림자): 협의는 묶음을 소비하지 않는다. 묶음 소비와 쉬는 시간은 한 번짜리 의견의 일이다(ADR-0022 8절).
            require(inputs.none { it.kind == InputKind.TRIGGER_CLUSTER }) { "a deliberation step does not consume clusters" }
            require(inputs.any { it.kind == InputKind.CLUSTER && it.ref == triggerClusterId.toString() }) {
                "a deliberation step links its trigger cluster"
            }
            if (step != DeliberationStep.DRAFT) require(inputs.any { it.kind == InputKind.REPLY_TO }) { "review and final reply to a step" }
            require(!copiedFromDraft || step == DeliberationStep.FINAL) { "only a final can be copied from the draft" }
        }
    }

    /** `input_snapshot` 정규화 JSON의 SHA-256. */
    val inputHash: String get() = sha256Hex(CanonicalJson.write(inputSnapshot))

    companion object {
        private const val PROBABILITY_SCALE = 8

        fun scaled(p: BigDecimal): BigDecimal = p.setScale(PROBABILITY_SCALE, RoundingMode.HALF_UP)

        /** 판단 보류: 확률 < 기준값. */
        fun withheld(
            probability: BigDecimal,
            threshold: BigDecimal,
        ): Boolean = probability < threshold
    }
}

/** 버린 출력과 실패 (운영 기록, 90일 보관). 메시지가 아니므로 불변 규칙 밖이다. */
data class AgentRejection(
    val id: UUID,
    val agent: AgentKind,
    val modelId: String,
    val promptVersion: String,
    val market: Market,
    val symbol: Symbol?,
    /** 묶음 ID나 기사 ID, 분위기는 `<시장>@<매매일>`. */
    val triggerRef: String,
    val inputHash: String?,
    val reason: RejectionReason,
    /** 응답을 받았을 때만, 앞 500자. */
    val rawExcerpt: String?,
    val createdAt: Instant,
) {
    companion object {
        const val EXCERPT_MAX = 500

        fun excerpt(raw: String?): String? = raw?.let { if (it.length <= EXCERPT_MAX) it else it.substring(0, EXCERPT_MAX) }
    }
}

/** 메시지 저장소. 메시지와 입력 링크는 한 트랜잭션으로 넣는다. 고치는 메서드는 없다. */
interface AgentMessageRepository {
    /** 넣었으면 true. 유일 인덱스에 걸리면(이미 같은 판단이 있음) false이고 아무것도 남지 않는다. */
    fun insert(message: AgentMessage): Boolean

    /** 이 기사들 가운데 이 모델·프롬프트 버전으로 공시 판정을 마친 것. */
    fun assessedArticles(
        articleIds: Collection<UUID>,
        modelId: String,
        promptVersion: String,
    ): Set<UUID>

    /** 이 기사들을 대상으로 한 공시 판정 전부(종목이 둘이면 종목마다), 오래된 것부터. */
    fun disclosuresFor(articleIds: Collection<UUID>): List<AgentMessage>

    fun mood(
        market: Market,
        sessionDate: LocalDate,
        promptVersion: String,
    ): AgentMessage?

    /** 그 시장의 가장 최근 분위기(저장 시각이 [asOf] 이하). */
    fun latestMood(
        market: Market,
        asOf: Instant,
    ): AgentMessage?

    /** 이미 의견이 소비한 묶음(`TRIGGER_CLUSTER` 링크가 있는 것). */
    fun consumedTriggerClusters(clusterIds: Collection<UUID>): Set<UUID>

    /** 종목마다 가장 최근 한 번짜리 의견(협의 단계가 아닌 것)의 저장 시각. 1단계 그림자의 협의는 쉬는 시간에 들지 않는다. */
    fun latestOpinionAt(targets: Collection<Pair<Market, Symbol>>): Map<Pair<Market, Symbol>, Instant>

    /**
     * 그림자 협의(ADR-0022 8절)를 기다리는 한 번짜리 의견: [since] 이후 저장된 [oneShotPromptVersion] 의견 가운데
     * 같은 부른 묶음에 [deliberationPromptVersion]의 최종이 아직 없는 것, 오래된 것부터.
     */
    fun awaitingDeliberation(
        since: Instant,
        oneShotPromptVersion: String,
        deliberationPromptVersion: String,
    ): List<AgentMessage>
}

interface AgentRejectionRepository {
    fun record(rejection: AgentRejection)

    /** 트리거마다 버린 횟수(다시 하는 횟수의 기준). */
    fun attempts(
        agent: AgentKind,
        triggerRefs: Collection<String>,
    ): Map<String, Int>

    /** 트리거마다 이 프롬프트 버전들로 버린 횟수(에이전트와 상관없이). 한 번짜리 의견과 협의가 서로의 횟수를 쓰지 않게 버전으로 나눈다. */
    fun attemptsFor(
        promptVersions: Collection<String>,
        triggerRefs: Collection<String>,
    ): Map<String, Int>

    /** 운영 기록이라 [before]보다 오래된 줄을 지운다. 지운 줄 수. */
    fun purgeOlderThan(before: Instant): Int
}
