package com.traid.agent.query

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class AgentKindView { DISCLOSURE, MARKET_MOOD, TRADE_OPINION, OPINION_REVIEW }

enum class DeliberationStepView { DRAFT, REVIEW, FINAL }

enum class OpinionActionView { BUY, SELL, HOLD }

enum class MoodStateView { RISK_ON, NEUTRAL, RISK_OFF, UNKNOWN }

enum class ImpactView { POSITIVE, NEGATIVE, NEUTRAL }

enum class InputKindView { ARTICLE, JUDGMENT, CLUSTER, TRIGGER_CLUSTER, MESSAGE, INDICATOR, REPLY_TO }

/** 지표 입력은 `<indicator_id>@<observed_at ISO>`, 나머지는 UUID 문자열이다. */
data class AgentInputView(
    val kind: InputKindView,
    val ref: String,
)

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
    val stepInput: Map<String, Any?> = emptyMap(),
)

data class AgentMessageFilter(
    val agent: AgentKindView? = null,
    val symbol: Symbol? = null,
    val market: Market? = null,
    val from: Instant? = null,
    val to: Instant? = null,
)

data class RejectionCountView(
    val agent: AgentKindView,
    val reason: String,
    val count: Int,
)

data class AgentStatsView(
    val agent: AgentKindView,
    val messages: Int,
    val withheld: Int,
    val late: Int,
    val withheldRate: BigDecimal?,
    val latencyP50Ms: Int?,
    val latencyP95Ms: Int?,
    val rejected: Int,
    /** ADR-0021 15절: 5%를 넘으면 상태 화면이 경고한다. */
    val rejectedRate: BigDecimal?,
)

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

data class DeliberationQueueView(
    val at: Instant?,
    val enabled: Boolean,
    val waiting: Int,
    val started: Int,
    val completed: Int,
    val closed: Int,
    val givenUp: Int,
    val lastFailure: String?,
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

interface AgentMessageQuery {
    fun recent(
        filter: AgentMessageFilter,
        limit: Int,
    ): List<AgentMessageView>

    fun byIds(ids: Collection<UUID>): List<AgentMessageView>

    fun inputs(messageId: UUID): List<AgentInputView>

    fun usingInput(
        kind: InputKindView,
        ref: String,
    ): List<AgentMessageView>

    fun moodOn(
        market: Market,
        sessionDate: LocalDate,
    ): AgentMessageView?

    fun summary(since: Instant): AgentSummaryView

    fun deliberation(deliberationId: UUID): List<AgentMessageView>

    fun byTriggerCluster(clusterId: UUID): List<AgentMessageView>
}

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
    val publishedAt: Instant?,
    val triggerClusterId: UUID?,
    val createdAt: Instant,
    /** ADR-0022: 초안은 `draft` 변형으로, 최종은 주 값으로 채점한다. 검토는 방향이 없어 채점하지 않는다. */
    val deliberationId: UUID? = null,
    val step: DeliberationStepView? = null,
)

data class DeliberationScoringView(
    val deliberationId: UUID,
    val draftMessageId: UUID?,
    val reviewMessageId: UUID?,
    val finalMessageId: UUID?,
    val copiedFromDraft: Boolean,
    val challenged: Boolean,
    val challenges: List<String>,
    val requests: List<String>,
    val followUpRequest: String?,
    val probabilityAdjustment: BigDecimal?,
)

interface AgentScoringQuery {
    fun after(
        createdAt: Instant?,
        messageId: UUID?,
        limit: Int,
    ): List<AgentScoringItemView>

    fun scoringItems(ids: Collection<UUID>): List<AgentScoringItemView>

    fun deliberations(deliberationIds: Collection<UUID>): List<DeliberationScoringView>
}
