package com.traid.agent.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** 의견을 부를 종목의 우선순위(ADR-0021 8절). 선언 순서가 우선순위다. */
enum class SymbolPriority { PAPER_HOLDING, ACCOUNT_HOLDING, WATCHLIST, INDEX_MEMBER }

data class TriggerJudgment(
    val judgmentId: UUID,
    val direction: JudgmentDirection,
    val probability: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
)

data class TriggerDisclosure(
    val messageId: UUID,
    val probability: BigDecimal,
    val withheld: Boolean,
    val materiality: Materiality,
)

data class TriggerCandidate(
    val clusterId: UUID,
    val symbol: Symbol,
    val market: Market,
    val kind: EventKind,
    val firstArticleId: UUID,
    val firstPublishedAt: Instant,
    val backfill: Boolean,
    val priority: SymbolPriority?,
    val judgment: TriggerJudgment? = null,
    val disclosure: TriggerDisclosure? = null,
    val attempts: Int = 0,
) {
    val triggerProbability: BigDecimal get() = judgment?.probability ?: disclosure?.probability ?: BigDecimal.ZERO
}

data class OpinionJob(
    val trigger: TriggerCandidate,
    val pending: List<TriggerCandidate>,
    val priority: SymbolPriority,
) {
    val symbol: Symbol get() = trigger.symbol
    val market: Market get() = trigger.market
    val clusters: List<TriggerCandidate> get() = listOf(trigger) + pending
}

data class OpinionTriggerConfig(
    val maxPerCycle: Int = 5,
    val maxQueue: Int = 200,
    val maxAttempts: Int = 2,
    val symbolCooldown: Duration = Duration.ofHours(2),
    val lateAfter: Duration = Duration.ofHours(6),
) {
    init {
        require(maxPerCycle >= 1 && maxQueue >= 1 && maxAttempts >= 1) { "opinion caps" }
        require(!symbolCooldown.isNegative && !lateAfter.isNegative && !lateAfter.isZero) { "opinion durations" }
    }
}

data class TriggerPlan(
    val jobs: List<OpinionJob>,
    val queued: Int,
    val waitingCooldown: Int,
    val deferred: Int,
    val skippedLate: Int,
    val droppedQueueFull: Int,
    val givenUp: Int,
    val notEligible: Map<String, Int>,
)
