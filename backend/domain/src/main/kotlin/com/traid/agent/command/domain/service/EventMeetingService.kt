package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.entity.MeetingTrigger
import com.traid.agent.command.domain.vo.EventMeetingHistory
import com.traid.agent.command.domain.vo.EventMeetingLimits
import com.traid.agent.command.domain.vo.MeetingTriggerKind
import com.traid.agent.command.domain.vo.TriggerSkipReason
import com.traid.common.Symbol
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/**
 * 사건 회의를 열지 정한다(ADR-0038 3절). 회의는 한 번에 하나만 돌고, 그것은 부르는 쪽이 지킨다.
 * 여는 사건과 열지 않는 사건(이유 포함)과 기다리는 사건으로 나눈다. 기다리는 사건은 기록하지 않고 다음 판단에 다시 든다.
 */
object EventMeetingService {
    data class Plan(
        val open: List<MeetingTrigger>,
        val skipped: List<Pair<MeetingTrigger, TriggerSkipReason>>,
        val waiting: List<MeetingTrigger>,
    )

    fun plan(
        triggers: List<MeetingTrigger>,
        history: EventMeetingHistory,
        holdings: Set<Symbol>,
        now: Instant,
        inSession: Boolean,
        limits: EventMeetingLimits,
    ): Plan {
        val ordered = triggers.sortedWith(compareBy({ it.observedAt }, { it.inputRef }))
        if (!inSession) return Plan(emptyList(), ordered.map { it to TriggerSkipReason.OUTSIDE_SESSION }, emptyList())

        val skipped = mutableListOf<Pair<MeetingTrigger, TriggerSkipReason>>()
        val live =
            ordered.filter { t ->
                val last = history.subjectMeetingAt[t.subject]
                val reason =
                    when {
                        t.observedAt.isBefore(now.minus(limits.maxAge)) -> TriggerSkipReason.STALE
                        t.kind == MeetingTriggerKind.INDEX_MOVE && holdings.isEmpty() -> TriggerSkipReason.NO_HOLDINGS
                        last != null && now.isBefore(last.plus(limits.subjectCooldown)) -> TriggerSkipReason.SUBJECT_COOLDOWN
                        else -> null
                    }
                if (reason != null) skipped += t to reason
                reason == null
            }
        if (live.isEmpty()) return Plan(emptyList(), skipped, emptyList())
        if (history.eventMeetingsToday >= limits.maxPerDay) {
            return Plan(emptyList(), skipped + live.map { it to TriggerSkipReason.DAILY_CAP }, emptyList())
        }
        val lastEnd = history.lastMeetingEndedAt
        if (lastEnd != null && now.isBefore(lastEnd.plus(limits.minGap))) return Plan(emptyList(), skipped, live)

        val subjects =
            live
                .map { it.subject }
                .distinct()
                .take(limits.maxSubjects)
                .toSet()
        val (open, waiting) = live.partition { it.subject in subjects }
        return Plan(open, skipped, waiting)
    }

    /** 등락률을 기준값 단위의 단계로 센다(+0.12, 0.05 → 2). 단계가 오를 때마다 새 사건이다. 기준 아래는 0이다. */
    fun moveBand(
        rate: BigDecimal,
        step: BigDecimal,
    ): Int = rate.divide(step, 0, RoundingMode.DOWN).toInt()
}
