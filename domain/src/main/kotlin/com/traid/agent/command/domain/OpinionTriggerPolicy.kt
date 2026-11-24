package com.traid.agent.command.domain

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

/**
 * 매매 의견의 트리거 (ADR-0021 8절). 순수 함수다. 대기열은 DB 상태(묶음, 판정, 링크)에서 매번 다시 만들므로 따로 저장하지 않는다.
 * 조건: 소급이 아님, 뉴스면 주 판정자의 판정이 판단 보류·늦음이 아니고 호재나 악재, 공시면 판단 보류가 아니고 중요도가 low가 아님,
 * 종목이 우선순위 등급 안, 첫 기사 발행 뒤 늦음 기준이 지나지 않음. 종목별 쉬는 시간 안이면 기다렸다가 모인 묶음을 의견 하나로 묶는다.
 */
object OpinionTriggerPolicy {
    const val BACKFILL = "backfill"
    const val NO_JUDGMENT = "no_primary_judgment"
    const val JUDGMENT_WITHHELD = "judgment_withheld"
    const val JUDGMENT_LATE = "judgment_late"
    const val JUDGMENT_NEUTRAL = "judgment_neutral"
    const val NO_DISCLOSURE = "no_disclosure_assessment"
    const val DISCLOSURE_WITHHELD = "disclosure_withheld"
    const val LOW_MATERIALITY = "low_materiality"
    const val NOT_TRADABLE = "not_a_tradable_symbol"

    private val ORDER: Comparator<TriggerCandidate> =
        compareBy<TriggerCandidate> { it.priority!!.ordinal }
            .thenByDescending { it.triggerProbability }
            .thenByDescending { it.firstPublishedAt }
            .thenBy { it.clusterId }

    fun plan(
        candidates: List<TriggerCandidate>,
        lastOpinionAt: Map<Pair<Market, Symbol>, Instant>,
        now: Instant,
        config: OpinionTriggerConfig = OpinionTriggerConfig(),
    ): TriggerPlan {
        val notEligible = linkedMapOf<String, Int>()

        fun skip(reason: String) {
            notEligible[reason] = (notEligible[reason] ?: 0) + 1
        }
        var late = 0
        var givenUp = 0
        val eligible = mutableListOf<TriggerCandidate>()
        for (c in candidates) {
            val reason = ineligibility(c)
            when {
                reason != null -> skip(reason)
                Duration.between(c.firstPublishedAt, now) > config.lateAfter -> late++
                c.attempts >= config.maxAttempts -> givenUp++
                else -> eligible += c
            }
        }
        val ordered = eligible.sortedWith(ORDER)
        val kept = ordered.take(config.maxQueue)
        val dropped = ordered.size - kept.size

        var waiting = 0
        val jobs = mutableListOf<OpinionJob>()
        for ((key, group) in kept.groupBy { it.market to it.symbol }) {
            val last = lastOpinionAt[key]
            if (last != null && !last.isAfter(now) && Duration.between(last, now) < config.symbolCooldown) {
                waiting += group.size
                continue
            }
            if (last != null && last.isAfter(now)) {
                // 시계가 어긋났다. 쉬는 시간 안으로 본다.
                waiting += group.size
                continue
            }
            val byOpening = group.sortedWith(compareBy<TriggerCandidate> { it.firstPublishedAt }.thenBy { it.clusterId })
            // 일의 순서는 그 종목의 묶음 가운데 대기열에서 가장 앞선 것을 따른다(groupBy는 대기열 순서를 지킨다).
            jobs += OpinionJob(byOpening.first(), byOpening.drop(1), group.first().priority!!)
        }
        val now5 = jobs.take(config.maxPerCycle)
        return TriggerPlan(
            jobs = now5,
            queued = kept.size,
            waitingCooldown = waiting,
            deferred = jobs.size - now5.size,
            skippedLate = late,
            droppedQueueFull = dropped,
            givenUp = givenUp,
            notEligible = notEligible,
        )
    }

    /** 조건을 못 채운 이유. 채웠으면 null. 늦음과 다시 하는 횟수는 따로 센다. */
    fun ineligibility(c: TriggerCandidate): String? {
        if (c.backfill) return BACKFILL
        if (c.priority == null) return NOT_TRADABLE
        return when (c.kind) {
            EventKind.NEWS -> {
                val j = c.judgment ?: return NO_JUDGMENT
                when {
                    j.withheld -> JUDGMENT_WITHHELD
                    j.late -> JUDGMENT_LATE
                    j.direction == JudgmentDirection.NEUTRAL -> JUDGMENT_NEUTRAL
                    else -> null
                }
            }
            EventKind.DISCLOSURE -> {
                val d = c.disclosure ?: return NO_DISCLOSURE
                when {
                    d.withheld -> DISCLOSURE_WITHHELD
                    d.materiality == Materiality.LOW -> LOW_MATERIALITY
                    else -> null
                }
            }
        }
    }
}
