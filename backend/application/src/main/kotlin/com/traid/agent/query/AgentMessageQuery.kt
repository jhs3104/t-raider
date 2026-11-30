package com.traid.agent.query

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

// agent 컨텍스트가 다른 컨텍스트와 화면에 내놓는 조회 (ADR-0021 1절). 형은 JDK·Kotlin 타입, common 타입, ...View 타입뿐이다.

enum class AgentKindView { DISCLOSURE, MARKET_MOOD, TRADE_OPINION, OPINION_REVIEW }

/** 협의의 단계(ADR-0022). 한 번짜리 의견과 다른 에이전트는 null이다. */
enum class DeliberationStepView { DRAFT, REVIEW, FINAL }

enum class OpinionActionView { BUY, SELL, HOLD }

enum class MoodStateView { RISK_ON, NEUTRAL, RISK_OFF, UNKNOWN }

enum class ImpactView { POSITIVE, NEGATIVE, NEUTRAL }

enum class InputKindView { ARTICLE, JUDGMENT, CLUSTER, TRIGGER_CLUSTER, MESSAGE, INDICATOR, REPLY_TO }

/** 입력 링크 한 줄. 지표는 `<indicator_id>@<observed_at ISO>`, 나머지는 UUID 문자열이다. */
data class AgentInputView(
    val kind: InputKindView,
    val ref: String,
)

/**
 * 에이전트 메시지 한 건. [label]은 저장한 주 값(`positive`, `risk_off`, `buy` 등)이고, 종류에 맞는 하나만 형이 있는 값으로도 낸다.
 * [reasons]는 모델이 쓴 근거(표시용)이고, [details]는 검증을 통과한 고정 출력 전체(분위기는 코드가 만든 저장 형식)다.
 */
data class AgentMessageView(
    val id: UUID,
    val agent: AgentKindView,
    val modelId: String,
    val promptVersion: String,
    val ruleVersion: String?,
    val market: Market,
    val symbol: Symbol?,
    val sessionDate: LocalDate?,
    val subjectArticleId: UUID?,
    val triggerClusterId: UUID?,
    val label: String,
    val opinionAction: OpinionActionView?,
    val moodState: MoodStateView?,
    val disclosureImpact: ImpactView?,
    val probability: BigDecimal,
    val threshold: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val reasons: List<String>,
    val details: Map<String, Any?>,
    val triggerKind: String,
    val latencyMs: Int?,
    val createdAt: Instant,
    val deliberationId: UUID? = null,
    val step: DeliberationStepView? = null,
    val copiedFromDraft: Boolean = false,
    /** 협의 단계의 입력 스냅샷(정해진 필드만). 최종이면 초안 필드, 반박 코드, 되묻기 결과(`followUp`)가 들어 있다. 나머지는 빈 Map. */
    val stepInput: Map<String, Any?> = emptyMap(),
)

data class AgentMessageFilter(
    val agent: AgentKindView? = null,
    val symbol: Symbol? = null,
    val market: Market? = null,
    val from: Instant? = null,
    val to: Instant? = null,
)

/** 버린 출력 사유별 수. */
data class RejectionCountView(
    val agent: AgentKindView,
    val reason: String,
    val count: Int,
)

/** 에이전트 하나의 상태: 메시지 수, 판단 보류 비율, 지연 p50·p95(ms). */
data class AgentStatsView(
    val agent: AgentKindView,
    val messages: Int,
    val withheld: Int,
    val late: Int,
    val withheldRate: BigDecimal?,
    val latencyP50Ms: Int?,
    val latencyP95Ms: Int?,
    val rejected: Int,
    /** 버린 출력 / (메시지 + 버린 출력). 5%를 넘으면 상태 화면이 경고한다(ADR-0021 15절). */
    val rejectedRate: BigDecimal?,
)

/** 의견 대기열의 마지막 상태(메모리). 프로세스가 켜진 뒤 한 번도 훑지 않았으면 [at]이 null이다. */
data class OpinionQueueView(
    val at: Instant?,
    val enabled: Boolean,
    val queued: Int,
    val running: Int,
    val waitingCooldown: Int,
    val deferred: Int,
    val skippedLate: Int,
    val droppedQueueFull: Int,
    val givenUp: Int,
    val notEligible: Map<String, Int>,
    val lastFailure: String?,
    val opinionsSinceStart: Long,
)

/** 그림자 협의의 마지막 훑기(메모리, ADR-0022). */
data class DeliberationQueueView(
    val at: Instant?,
    val enabled: Boolean,
    val waiting: Int,
    val started: Int,
    val completed: Int,
    val closed: Int,
    val givenUp: Int,
    val lastFailure: String?,
    /** 기간 안에 저장한 협의 단계 메시지(초안, 검토, 최종) 수, 그 가운데 최종 수, 협의에서 버린 출력(`opinion-v3`, `review-v1`). */
    val messages: Int = 0,
    val finals: Int = 0,
    val rejected: Int = 0,
    val rejectedRate: BigDecimal? = null,
)

data class AgentSummaryView(
    val since: Instant,
    val llmModelId: String,
    val llmEnabled: Boolean,
    val agents: List<AgentStatsView>,
    val rejections: List<RejectionCountView>,
    val opinionQueue: OpinionQueueView,
    val alerts: List<String>,
    val deliberationQueue: DeliberationQueueView? = null,
)

/** 메시지와 입력 링크와 흐름(기사에서 메시지를 거꾸로 찾기)을 읽는다. */
interface AgentMessageQuery {
    fun recent(
        filter: AgentMessageFilter,
        limit: Int,
    ): List<AgentMessageView>

    fun byIds(ids: Collection<UUID>): List<AgentMessageView>

    fun inputs(messageId: UUID): List<AgentInputView>

    /** 이 입력을 가리키는 메시지(예: 기사 → 공시 판정, 묶음 → 의견), 오래된 것부터. */
    fun usingInput(
        kind: InputKindView,
        ref: String,
    ): List<AgentMessageView>

    /** 그 시장·매매일의 분위기. 없으면 null. */
    fun moodOn(
        market: Market,
        sessionDate: LocalDate,
    ): AgentMessageView?

    fun summary(since: Instant): AgentSummaryView

    /** 협의 하나의 단계 메시지, 초안 → 검토 → 최종 순서. */
    fun deliberation(deliberationId: UUID): List<AgentMessageView>

    /** 이 묶음이 부른 의견과 협의 단계 전부(한 번짜리 의견과 협의를 짝으로 보인다), 오래된 것부터. */
    fun byTriggerCluster(clusterId: UUID): List<AgentMessageView>
}

/**
 * 채점용 한 건 (ADR-0021 1절). evaluation은 agent의 표나 command를 읽지 않고 이것만 읽는다.
 * [label]은 저장한 주 값이고, 종류에 맞는 형이 있는 값이 함께 온다. [numericState]·[llmState]는 분위기만.
 */
data class AgentScoringItemView(
    val messageId: UUID,
    val agent: AgentKindView,
    val modelId: String,
    val promptVersion: String,
    val market: Market,
    val symbol: Symbol?,
    val label: String,
    val opinionAction: OpinionActionView?,
    val moodState: MoodStateView?,
    val numericState: MoodStateView?,
    val llmState: MoodStateView?,
    val disclosureImpact: ImpactView?,
    val probability: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val sessionDate: LocalDate?,
    val subjectArticleId: UUID?,
    /** 공시 판정의 대상 기사 발행 시각. 다른 에이전트는 null. */
    val publishedAt: Instant?,
    /** 의견을 부른 묶음(같은 사건 비교용). 다른 에이전트는 null. */
    val triggerClusterId: UUID?,
    val createdAt: Instant,
    /** 협의 단계면 협의 ID와 단계(ADR-0022). 초안은 `draft` 변형으로, 최종은 주 값으로 채점한다. 검토는 방향이 없어 채점하지 않는다. */
    val deliberationId: UUID? = null,
    val step: DeliberationStepView? = null,
)

/**
 * 협의 하나의 채점용 요약 (ADR-0022 4절). 반박 코드와 요청은 저장한 값(`MOOD_AGAINST` 등)이고, [followUpRequest]는 실제로 실행한 되묻기다.
 * 닫힌 협의는 [finalMessageId]가 null이다.
 */
data class DeliberationScoringView(
    val deliberationId: UUID,
    val draftMessageId: UUID?,
    val reviewMessageId: UUID?,
    val finalMessageId: UUID?,
    val copiedFromDraft: Boolean,
    /** 검토가 반박했는가(`NONE`만이면 false). 반박의 뜻은 agent가 정한다. */
    val challenged: Boolean,
    /** 반박 코드(`NONE` 제외). */
    val challenges: List<String>,
    val requests: List<String>,
    val followUpRequest: String?,
    val probabilityAdjustment: BigDecimal?,
)

interface AgentScoringQuery {
    /** 커서(저장 시각, 메시지 ID) 뒤의 메시지, 오래된 것부터 [limit]개. 커서가 null이면 처음부터. */
    fun after(
        createdAt: Instant?,
        messageId: UUID?,
        limit: Int,
    ): List<AgentScoringItemView>

    fun scoringItems(ids: Collection<UUID>): List<AgentScoringItemView>

    /** 이 협의들의 단계 요약. */
    fun deliberations(deliberationIds: Collection<UUID>): List<DeliberationScoringView>
}
