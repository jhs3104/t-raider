package com.traid.support.web

import com.traid.agent.query.AgentInputView
import com.traid.agent.query.AgentKindView
import com.traid.agent.query.AgentMessageFilter
import com.traid.agent.query.AgentMessageQuery
import com.traid.agent.query.AgentMessageView
import com.traid.agent.query.AgentSummaryView
import com.traid.agent.query.DeliberationStepView
import com.traid.agent.query.InputKindView
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.evaluation.query.AgentAccuracyQuery
import com.traid.evaluation.query.AgentAccuracyView
import com.traid.judgment.query.JudgmentQuery
import com.traid.news.query.ArticleQuery
import com.traid.news.query.EventClusterQuery
import com.traid.trading.query.TradingQuery
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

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

/**
 * 에이전트 팀(ADR-0021)의 상태, 메시지, 흐름, 적중률. 읽기만 한다(쓰기 API는 없다).
 * 각 컨텍스트의 query 패키지만 쓴다.
 */
@RestController
class AgentController(
    private val messages: AgentMessageQuery,
    private val accuracy: AgentAccuracyQuery,
    private val articles: ArticleQuery,
    private val judgments: JudgmentQuery,
    private val clusters: EventClusterQuery,
    private val trading: TradingQuery,
    private val names: OverviewAssembler,
    private val clock: Clock,
) {
    @GetMapping("/api/agents/summary")
    fun summary(
        @RequestParam(defaultValue = "24") sinceHours: Int,
    ): AgentSummaryView {
        if (sinceHours !in 1..MAX_SINCE_HOURS) throw BadRequestException("sinceHours는 1에서 $MAX_SINCE_HOURS 사이여야 합니다")
        return messages.summary(clock.instant().minus(Duration.ofHours(sinceHours.toLong())))
    }

    @GetMapping("/api/agents/messages")
    fun messages(
        @RequestParam(required = false) agent: String?,
        @RequestParam(required = false) market: String?,
        @RequestParam(required = false) symbol: String?,
        @RequestParam(defaultValue = "50") limit: Int,
    ): List<AgentMessageDto> {
        if (limit !in 1..MAX_MESSAGES) throw BadRequestException("limit은 1에서 $MAX_MESSAGES 사이여야 합니다")
        val filter =
            AgentMessageFilter(
                agent = agent?.takeIf { it.isNotBlank() }?.let(::parseAgent),
                market = market?.takeIf { it.isNotBlank() }?.let(::parseMarket),
                symbol = symbol?.takeIf { it.isNotBlank() }?.let(::parseSymbol),
            )
        return toDtos(messages.recent(filter, limit))
    }

    @GetMapping("/api/agents/messages/{id}/flow")
    fun flow(
        @PathVariable id: String,
    ): AgentFlowDto {
        val messageId = runCatching { UUID.fromString(id) }.getOrNull() ?: throw BadRequestException("메시지 ID가 올바르지 않습니다")
        val message = messages.byIds(listOf(messageId)).firstOrNull() ?: throw NotFoundException("메시지가 없습니다")
        val inputs = messages.inputs(messageId)
        val upstream = messages.byIds(inputs.uuids(InputKindView.MESSAGE)).sortedBy { it.createdAt }
        val downstream = messages.usingInput(InputKindView.MESSAGE, messageId.toString())

        val judgmentList = judgments.byIds(inputs.uuids(InputKindView.JUDGMENT)).sortedBy { it.judgedAt }
        val triggerIds = inputs.uuids(InputKindView.TRIGGER_CLUSTER).toSet()
        val clusterList =
            clusters
                .clusters((triggerIds + inputs.uuids(InputKindView.CLUSTER)).distinct())
                .sortedBy { it.firstPublishedAt }
        // 기사(사실): 입력 링크의 기사, 판정이 본 기사, 묶음의 첫 기사, 앞선 공시 판정의 대상 기사.
        val articleIds =
            (
                inputs.uuids(InputKindView.ARTICLE) +
                    judgmentList.map { it.articleId } +
                    clusterList.map { it.firstArticleId } +
                    upstream.mapNotNull { it.subjectArticleId } +
                    listOfNotNull(message.subjectArticleId)
            ).distinct()
        val articleList = if (articleIds.isEmpty()) emptyList() else articles.byIds(articleIds).sortedBy { it.publishedAt }

        // 주문은 agentMessageIds로 이 메시지나 이 메시지를 입력으로 쓴 메시지(의견)를 가리킨다. 최근 주문만 훑는다.
        val related = (listOf(message) + downstream).map { it.id.toString() }.toSet()
        val recentOrders = trading.orders(ORDER_SCAN)
        val orderList = recentOrders.filter { o -> o.agentMessageIds.any { it in related } }.sortedBy { it.createdAt }

        val dtos = toDtos(listOf(message) + upstream + downstream)
        return AgentFlowDto(
            message = dtos.first(),
            inputs = inputs.map { AgentInputDto(it.kind.name, it.ref) },
            upstream = dtos.subList(1, 1 + upstream.size),
            downstream = dtos.subList(1 + upstream.size, dtos.size),
            articles =
                articleList.map {
                    FlowArticleDto(
                        it.id.toString(),
                        it.title,
                        it.url,
                        it.sourceType.name,
                        it.publisher,
                        it.publishedAt,
                    )
                },
            judgments =
                judgmentList.map {
                    FlowJudgmentDto(
                        it.id.toString(),
                        it.articleId.toString(),
                        it.modelId,
                        it.promptVersion,
                        it.verdict.name,
                        it.verdict.label,
                        it.probability,
                        it.withheld,
                        it.late,
                        it.reason,
                        it.judgedAt,
                    )
                },
            clusters =
                clusterList.map {
                    FlowClusterDto(
                        it.id.toString(),
                        it.kind.name,
                        it.market,
                        it.symbol?.value,
                        it.firstArticleId.toString(),
                        it.firstPublishedAt,
                        it.articleCount,
                        it.algorithmVersion,
                        it.id in triggerIds,
                    )
                },
            indicators =
                inputs.filter { it.kind == InputKindView.INDICATOR }.map {
                    val at = it.ref.indexOf('@')
                    if (at < 0) FlowIndicatorDto(it.ref, null) else FlowIndicatorDto(it.ref.substring(0, at), it.ref.substring(at + 1))
                },
            orders =
                orderList.map {
                    FlowOrderDto(
                        it.id,
                        it.mode,
                        it.status,
                        it.ruleId,
                        it.side,
                        it.symbol,
                        it.market,
                        it.quantity,
                        it.limitPrice,
                        it.fillPrice,
                        it.createdAt,
                        it.agentMessageIds,
                    )
                },
            ordersScanned = recentOrders.size,
            deliberation = message.deliberationId?.let(::deliberationOf),
        )
    }

    private fun deliberationOf(id: UUID): DeliberationFlowDto? {
        val steps = messages.deliberation(id)
        if (steps.isEmpty()) return null
        val final = steps.firstOrNull { it.step == DeliberationStepView.FINAL }

        @Suppress("UNCHECKED_CAST")
        val followUp = final?.stepInput?.get("followUp") as? Map<String, Any?>
        val oneShot =
            steps
                .firstNotNullOfOrNull { it.triggerClusterId }
                ?.let { messages.byTriggerCluster(it) }
                ?.filter { it.agent == AgentKindView.TRADE_OPINION && it.step == null }
                ?.maxByOrNull { it.createdAt }
        val dtos = toDtos(steps + listOfNotNull(oneShot))
        return DeliberationFlowDto(
            id = id.toString(),
            complete = final != null,
            steps = dtos.take(steps.size),
            followUp = followUp,
            oneShot = if (oneShot != null) dtos.last() else null,
        )
    }

    @GetMapping("/api/agents/accuracy")
    fun accuracy(): AgentAccuracyView = accuracy.accuracy()

    private fun toDtos(list: List<AgentMessageView>): List<AgentMessageDto> {
        val byName = names.namesOf(list.mapNotNull { it.symbol }.distinct())
        return list.map { it.toDto(it.symbol?.let(byName::get)) }
    }

    private fun AgentMessageView.toDto(name: String?) =
        AgentMessageDto(
            id.toString(),
            agent.name,
            modelId,
            promptVersion,
            ruleVersion,
            market,
            symbol?.value,
            name,
            sessionDate,
            subjectArticleId?.toString(),
            triggerClusterId?.toString(),
            label,
            probability,
            threshold,
            withheld,
            late,
            reasons,
            details,
            triggerKind,
            latencyMs,
            createdAt,
            deliberationId?.toString(),
            step?.name,
            copiedFromDraft,
        )

    private fun List<AgentInputView>.uuids(kind: InputKindView): List<UUID> =
        filter { it.kind == kind }.mapNotNull { runCatching { UUID.fromString(it.ref) }.getOrNull() }.distinct()

    private fun parseAgent(value: String): AgentKindView =
        AgentKindView.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw BadRequestException("agent는 DISCLOSURE, MARKET_MOOD, TRADE_OPINION, OPINION_REVIEW 중 하나여야 합니다")

    private fun parseMarket(value: String): Market =
        Market.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw BadRequestException("market은 KR 또는 US여야 합니다")

    private fun parseSymbol(value: String): Symbol =
        runCatching { Symbol(value.trim().uppercase()) }.getOrNull() ?: throw BadRequestException("symbol이 올바르지 않습니다")

    private companion object {
        const val MAX_MESSAGES = 200
        const val MAX_SINCE_HOURS = 24 * 30

        /** 흐름에서 주문을 찾을 때 훑는 최근 주문 수. */
        const val ORDER_SCAN = 500
    }
}
