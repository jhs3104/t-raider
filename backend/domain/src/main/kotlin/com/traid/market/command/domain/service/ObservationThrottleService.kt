package com.traid.market.command.domain.service

import com.traid.market.command.domain.entity.IndicatorObservation
import java.time.Duration

/** 같은 지표의 직전 기록과 견주어 새 점을 남길지 정한다. 한 지표당 분당 한 줄을 넘기지 않는다. */
object ObservationThrottleService {
    val MIN_GAP: Duration = Duration.ofMinutes(1)

    fun shouldRecord(
        last: IndicatorObservation?,
        candidate: IndicatorObservation,
    ): Boolean {
        if (last == null) return true
        val changed = candidate.observedAt != last.observedAt || candidate.value.compareTo(last.value) != 0
        val farEnough = !candidate.observedAt.isBefore(last.observedAt.plus(MIN_GAP))
        return changed && farEnough
    }
}
