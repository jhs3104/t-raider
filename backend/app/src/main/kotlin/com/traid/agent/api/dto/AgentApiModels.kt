package com.traid.agent.api.dto

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

data class AgentMessageDto(
    val id: String,
    val agent: String,
    val modelId: String,
    val promptVersion: String,
    val ruleVersion: String?,
    val market: Market,
    val symbol: String?,
    val name: String?,
    val sessionDate: LocalDate?,
    val subjectArticleId: String?,
    val triggerClusterId: String?,
    val label: String,
    val probability: BigDecimal,
    val threshold: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val reasons: List<String>,
    val details: Map<String, Any?>,
    val triggerKind: String,
    val latencyMs: Int?,
    val createdAt: Instant,
    val deliberationId: String?,
    val step: String?,
    val copiedFromDraft: Boolean,
)

data class DeliberationFlowDto(
    val id: String,
    val complete: Boolean,
    val steps: List<AgentMessageDto>,
    val followUp: Map<String, Any?>?,
    val oneShot: AgentMessageDto?,
)

data class AgentInputDto(
    val kind: String,
    val ref: String,
)

/** 흐름에 나오는 기사(사실). 공식 API가 준 제목·링크·출처만 싣는다. */
data class FlowArticleDto(
    val id: String,
    val title: String,
    val url: String,
    val sourceType: String,
    val publisher: String?,
    val publishedAt: Instant,
)

data class FlowJudgmentDto(
    val id: String,
    val articleId: String,
    val modelId: String,
    val promptVersion: String,
    val verdict: String,
    val label: String,
    val probability: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val reason: String?,
    val judgedAt: Instant,
)

data class FlowClusterDto(
    val id: String,
    val kind: String,
    val market: Market,
    val symbol: String?,
    val firstArticleId: String,
    val firstPublishedAt: Instant,
    val articleCount: Int,
    val algorithmVersion: String,
    val trigger: Boolean,
)

data class FlowIndicatorDto(
    val id: String,
    val observedAt: String?,
)

data class FlowOrderDto(
    val id: String,
    val mode: String,
    val status: String,
    val ruleId: String,
    val side: String,
    val symbol: String,
    val market: Market,
    val quantity: Int,
    val limitPrice: BigDecimal,
    val fillPrice: BigDecimal?,
    val createdAt: Instant,
    val agentMessageIds: List<String>,
)

data class AgentFlowDto(
    val message: AgentMessageDto,
    val inputs: List<AgentInputDto>,
    val upstream: List<AgentMessageDto>,
    val downstream: List<AgentMessageDto>,
    val articles: List<FlowArticleDto>,
    val judgments: List<FlowJudgmentDto>,
    val clusters: List<FlowClusterDto>,
    val indicators: List<FlowIndicatorDto>,
    val orders: List<FlowOrderDto>,
    val ordersScanned: Int,
    val deliberation: DeliberationFlowDto?,
)
