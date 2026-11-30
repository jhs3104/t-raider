package com.traid.agent.api.dto

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

/** 에이전트 메시지 한 건(화면용). [name]은 종목 이름(찾지 못하면 null), [details]는 검증을 통과한 고정 출력 전체다. */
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
    /** 협의(ADR-0022). 한 번짜리 의견과 다른 에이전트는 null·null·false. */
    val deliberationId: String?,
    val step: String?,
    val copiedFromDraft: Boolean,
)

/**
 * 협의 하나(ADR-0022 7절): 초안 → 검토 → 최종을 한 줄로. [followUp]은 코드가 가져온 사실(최종의 입력에 든 것)이고,
 * [oneShot]은 같은 부른 묶음의 한 번짜리 의견(1단계에서 엔진이 쓰는 것)이다. [complete]가 false면 최종 없이 닫힌 협의다.
 */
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

/** 흐름에 나오는 뉴스 판정(AI 판단). 의견의 입력 링크 JUDGMENT를 judgment 조회로 푼 것. */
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

/** 흐름에 나오는 사건 묶음. [trigger]가 true면 이 메시지를 부른 묶음이다. */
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

/** 지표 관측 입력 `<indicator_id>@<observed_at>`. */
data class FlowIndicatorDto(
    val id: String,
    val observedAt: String?,
)

/** 이 메시지(또는 이 메시지를 입력으로 쓴 메시지)에 기댄 모의 주문. */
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

/**
 * 메시지 하나의 흐름: 입력 링크, 그것을 푼 기사·판정·묶음·지표, 앞선 메시지(입력 MESSAGE), 이 메시지를 입력으로 쓴 메시지, 이어진 모의 주문.
 * [ordersScanned]는 주문을 찾으려고 훑은 최근 주문 수다(그보다 오래된 주문은 찾지 않는다).
 */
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
