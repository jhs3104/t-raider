package com.traid.agent.command.domain.vo

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 매매 의견의 방향 (용어집). 주문이 아니다. */
enum class OpinionAction(
    val wire: String,
) {
    BUY("buy"),
    SELL("sell"),
    HOLD("hold"),
    ;

    companion object {
        fun fromWire(s: String?): OpinionAction? = entries.firstOrNull { it.wire == s }
    }
}

/** 매매 의견 (`opinion-v2`, v1과 출력 형식은 같다). [basis]는 모델이 무엇을 근거로 삼았는지(enum), [reasons]는 표시용 자유 글이다. */
data class TradeOpinion(
    val action: OpinionAction,
    val probability: BigDecimal,
    val basis: List<String>,
    val reasons: List<String>,
) {
    fun payload(): Map<String, Any?> = mapOf("action" to action.wire, "probability" to probability, "basis" to basis, "reasons" to reasons)

    companion object {
        const val PROMPT_VERSION = "opinion-v2"

        fun from(valid: Validation.Valid): TradeOpinion {
            val v = valid.values
            return TradeOpinion(
                OpinionAction.fromWire(v["action"] as String)!!,
                v["probability"] as BigDecimal,
                (v["basis"] as List<*>).map { it as String },
                (v["reasons"] as List<*>).map { it as String },
            )
        }

        /**
         * 의견 메시지. 입력 링크: 소비한 묶음마다 `TRIGGER_CLUSTER`(부른 묶음과 쉬는 시간에 모인 묶음), 그 밖에 입력에 실은 묶음(`CLUSTER`),
         * 판정(`JUDGMENT`), 공시 판정·분위기(`MESSAGE`). 늦음: 부른 묶음의 첫 기사 발행 뒤 [lateAfter]가 지나 저장.
         */
        fun message(
            id: UUID,
            opinion: TradeOpinion,
            modelId: String,
            snapshot: OpinionInputSnapshot,
            triggerClusterId: UUID,
            consumedClusterIds: List<UUID>,
            triggerFirstPublishedAt: Instant,
            threshold: BigDecimal,
            lateAfter: Duration,
            latencyMs: Int?,
            createdAt: Instant,
        ): AgentMessage {
            val p = AgentMessage.scaled(opinion.probability)
            val consumed = (listOf(triggerClusterId) + consumedClusterIds).distinct()
            val links =
                consumed.map { AgentMessageInput.of(InputKind.TRIGGER_CLUSTER, it) } +
                    snapshot.events
                        .map { it.clusterId }
                        .filter { it !in consumed }
                        .map { AgentMessageInput.of(InputKind.CLUSTER, it) } +
                    snapshot.judgmentIds().map { AgentMessageInput.of(InputKind.JUDGMENT, it) } +
                    snapshot.messageIds().map { AgentMessageInput.of(InputKind.MESSAGE, it) }
            return AgentMessage(
                id = id,
                agent = AgentKind.TRADE_OPINION,
                modelId = modelId,
                promptVersion = PROMPT_VERSION,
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
                late = Duration.between(triggerFirstPublishedAt, createdAt) > lateAfter,
                payload = opinion.payload(),
                inputSnapshot = snapshot.toMap(),
                triggerKind = TriggerKind.EVENT,
                latencyMs = latencyMs,
                createdAt = createdAt,
                inputs = links.distinct(),
            )
        }
    }
}

// ---- 의견의 입력: 코드가 계산한 정해진 필드만 (ADR-0021 4·5절) ----
// 자유 글 필드는 없다. 문자열은 종목 코드, 종목 이름(상장 종목 표의 값), 모델 ID뿐이다. 근거(reasons)와 기사 글은 싣지 않는다.
enum class HoldingExitPolicy { FIXED, LEVEL }

enum class EventKind(
    val wire: String,
) {
    NEWS("news"),
    DISCLOSURE("disclosure"),
}

/** 의견 입력에서 묶음의 자리: 이 의견을 부른 묶음, 쉬는 시간에 함께 모인 묶음, 이미 다른 의견이 소비한 묶음. */
enum class EventRole(
    val wire: String,
) {
    TRIGGER("trigger"),
    PENDING("pending"),
    RECENT("recent"),
}

/** 판정의 방향을 agent가 자기 것으로 둔다(판정 컨텍스트의 enum을 가져오지 않는다). */
enum class JudgmentDirection(
    val wire: String,
) {
    POSITIVE("positive"),
    NEGATIVE("negative"),
    NEUTRAL("neutral"),
}

enum class TrendDirection(
    val wire: String,
) {
    RISING("rising"),
    FALLING("falling"),
}

/** 모의 보유 종목(엔진). 보유하지 않았으면 [held] false이고 나머지는 null이다. */
data class HoldingFacts(
    val held: Boolean,
    val tradingDaysHeld: Int? = null,
    val unrealizedPct: Double? = null,
    val exitPolicy: HoldingExitPolicy? = null,
) {
    fun toMap(): Map<String, Any?> =
        if (!held) {
            mapOf("held" to false)
        } else {
            mapOf("held" to true, "tradingDaysHeld" to tradingDaysHeld, "unrealizedPct" to unrealizedPct, "exitPolicy" to exitPolicy?.name)
        }
}

/** 묶음 첫 기사에 대한 주 판정자의 판정. 판단 보류면 방향과 확률을 싣지 않는다. */
data class JudgmentFacts(
    val judgmentId: UUID,
    val direction: JudgmentDirection?,
    val probability: Double?,
    val withheld: Boolean,
    val modelId: String,
) {
    fun toMap(): Map<String, Any?> =
        if (withheld) {
            mapOf("withheld" to true, "modelId" to modelId)
        } else {
            mapOf("direction" to direction?.wire, "probability" to probability, "modelId" to modelId)
        }
}

data class DisclosureFacts(
    val messageId: UUID,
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

/** 그 종목의 최근 사건 묶음 하나. 뉴스 묶음은 판정을, 공시 묶음은 공시 판정만 싣는다(같은 공시를 두 번 세지 않는다). */
data class EventFacts(
    val clusterId: UUID,
    val kind: EventKind,
    val role: EventRole,
    val firstPublishedAt: Instant,
    val articleCount: Int,
    val judgment: JudgmentFacts? = null,
    val disclosure: DisclosureFacts? = null,
) {
    fun toMap(): Map<String, Any?> =
        buildMap {
            put("clusterId", clusterId)
            put("kind", kind.wire)
            put("role", role.wire)
            put("firstPublishedAt", firstPublishedAt)
            put("articleCount", articleCount)
            if (kind == EventKind.NEWS) judgment?.let { put("judgment", it.toMap()) }
            if (kind == EventKind.DISCLOSURE) disclosure?.let { put("disclosure", it.toMap()) }
        }
}

data class JudgmentCounts(
    val positive: Int,
    val negative: Int,
    val neutral: Int,
    val withheld: Int,
) {
    fun toMap(): Map<String, Any?> = mapOf("positive" to positive, "negative" to negative, "neutral" to neutral, "withheld" to withheld)
}

data class LevelFacts(
    val distanceAtr: Double,
    val touches: Int,
) {
    fun toMap(): Map<String, Any?> = mapOf("distanceAtr" to distanceAtr, "touches" to touches)
}

data class TrendFacts(
    val direction: TrendDirection,
    val broken: Boolean,
) {
    fun toMap(): Map<String, Any?> = mapOf("direction" to direction.wire, "broken" to broken)
}

/** 완결된 일봉의 자동 선(시장 컨텍스트의 계산값)에서 만든 숫자. 퍼센트 값은 퍼센트 단위다. */
data class ChartFacts(
    val asOfBar: LocalDate,
    val close: Double,
    val smaGapPct20: Double,
    val return5dPct: Double,
    val return20dPct: Double,
    val atrPct: Double?,
    val volumeRatio20: Double?,
    val nearestSupport: LevelFacts?,
    val nearestResistance: LevelFacts?,
    val trend: TrendFacts?,
) {
    fun toMap(): Map<String, Any?> =
        mapOf(
            "asOfBar" to asOfBar,
            "close" to close,
            "smaGapPct20" to smaGapPct20,
            "return5dPct" to return5dPct,
            "return20dPct" to return20dPct,
            "atrPct" to atrPct,
            "volumeRatio20" to volumeRatio20,
            "nearestSupport" to nearestSupport?.toMap(),
            "nearestResistance" to nearestResistance?.toMap(),
            "trend" to trend?.toMap(),
        )
}

data class MoodFacts(
    val messageId: UUID,
    val state: MoodState,
    val probability: Double,
    val sessionDate: LocalDate,
) {
    fun toMap(): Map<String, Any?> = mapOf("state" to state.wire, "probability" to probability, "sessionDate" to sessionDate)
}

/**
 * 매매 의견의 입력 (ADR-0021 5절). 모두 코드가 계산한다. 그 종목에 대한 이전 매매 의견은 넣지 않는다(자기 답을 다시 먹으면 굳는다).
 * 메시지·판정 ID는 입력 링크로 남기고 프롬프트에는 싣지 않는다(묶음 ID만 싣는다).
 */
data class OpinionInputSnapshot(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val asOf: Instant,
    val holding: HoldingFacts,
    val events: List<EventFacts>,
    val recentJudgments5d: JudgmentCounts,
    val chart: ChartFacts?,
    val mood: MoodFacts?,
) {
    init {
        require(events.size <= MAX_EVENTS) { "at most $MAX_EVENTS events" }
        require(name.length <= NAME_MAX) { "name" }
    }

    fun toMap(): Map<String, Any?> =
        mapOf(
            "symbol" to symbol.value,
            "market" to market.name,
            "name" to name,
            "asOf" to asOf,
            "holding" to holding.toMap(),
            "events" to events.map { it.toMap() },
            "recentJudgments5d" to recentJudgments5d.toMap(),
            "chart" to chart?.toMap(),
            "mood" to mood?.toMap(),
        )

    fun judgmentIds(): List<UUID> = events.mapNotNull { e -> e.judgment?.judgmentId?.takeIf { e.kind == EventKind.NEWS } }

    fun messageIds(): List<UUID> =
        events.mapNotNull { e -> e.disclosure?.messageId?.takeIf { e.kind == EventKind.DISCLOSURE } } + listOfNotNull(mood?.messageId)

    companion object {
        const val MAX_EVENTS = 10
        const val NAME_MAX = 100
        val EVENTS_WINDOW: Duration = Duration.ofHours(72)
    }
}
