package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.EventKind
import com.traid.agent.command.domain.vo.JudgmentDirection
import com.traid.agent.command.domain.vo.Materiality
import com.traid.agent.command.domain.vo.OpinionJob
import com.traid.agent.command.domain.vo.OpinionTriggerConfig
import com.traid.agent.command.domain.vo.TriggerCandidate
import com.traid.agent.command.domain.vo.TriggerPlan
import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Duration
import java.time.Instant

/**
 * 매매 의견의 트리거 (ADR-0021 8절). 순수 함수다. 대기열은 DB 상태(묶음, 판정, 링크)에서 매번 다시 만들므로 따로 저장하지 않는다.
 * 조건: 소급이 아님, 뉴스면 주 판정자의 판정이 판단 보류·늦음이 아니고 호재나 악재, 공시면 판단 보류가 아니고 중요도가 low가 아님,
 * 종목이 우선순위 등급 안, 첫 기사 발행 뒤 늦음 기준이 지나지 않음. 종목별 쉬는 시간 안이면 기다렸다가 모인 묶음을 의견 하나로 묶는다.
 */
object OpinionTriggerPolicyService {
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
