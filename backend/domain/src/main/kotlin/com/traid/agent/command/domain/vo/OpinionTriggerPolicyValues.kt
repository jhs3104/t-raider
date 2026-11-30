package com.traid.agent.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** 의견을 부를 종목의 우선순위 등급 (ADR-0021 8절). 선언 순서가 우선순위다. 어디에도 없는 발견 종목은 부르지 않는다. */
enum class SymbolPriority { PAPER_HOLDING, ACCOUNT_HOLDING, WATCHLIST, INDEX_MEMBER }

/** 뉴스 묶음 첫 기사에 대한 주 판정자의 판정(트리거 조건에 쓰는 것만). */
data class TriggerJudgment(
    val judgmentId: UUID,
    val direction: JudgmentDirection,
    val probability: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
)

/** 공시 묶음 첫 기사의 공시 판정(트리거 조건에 쓰는 것만). */
data class TriggerDisclosure(
    val messageId: UUID,
    val probability: BigDecimal,
    val withheld: Boolean,
    val materiality: Materiality,
)

/** 아직 의견을 부르지 않은 묶음 하나. 첫 구성원(NEW)이 [symbol]에 대한 것이다. */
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
    /** 이 묶음으로 의견을 부르다 버린 횟수. */
    val attempts: Int = 0,
) {
    /** 대기열 순서의 둘째 열쇠: 판정 확률(공시는 공시 판정 확률). */
    val triggerProbability: BigDecimal get() = judgment?.probability ?: disclosure?.probability ?: BigDecimal.ZERO
}

/** 의견 하나를 부를 일: 가장 먼저 열린 묶음이 [trigger]이고 나머지는 함께 소비된다([pending]). */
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

/** 한 번의 훑기 결과. 숫자는 상태 화면에 그대로 나간다. */
data class TriggerPlan(
    val jobs: List<OpinionJob>,
    /** 조건을 채워 대기열에 든 묶음 수(넘쳐서 버린 것 제외). */
    val queued: Int,
    /** 종목별 쉬는 시간이라 기다리는 묶음 수. */
    val waitingCooldown: Int,
    /** 이번 순환 상한을 넘어 다음으로 미룬 일 수. */
    val deferred: Int,
    val skippedLate: Int,
    val droppedQueueFull: Int,
    val givenUp: Int,
    /** 조건을 못 채운 묶음의 사유별 수. */
    val notEligible: Map<String, Int>,
)
