package com.traid.market.command.domain

import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

/**
 * 어느 시각의 지표 값 한 점. 규칙과 백테스트가 "T 시각에 값이 얼마였나"를 물을 수 있도록 남긴다.
 * observedAt은 출처가 말하는 값의 시각(asOf)이고, 기록한 시각이 아니다. changeRate는 소수 비율이다.
 */
data class IndicatorObservation(
    val indicatorId: String,
    val observedAt: Instant,
    val value: BigDecimal,
    val changeRate: BigDecimal?,
    val source: String,
)

/** 같은 지표의 직전 기록과 견주어 새 점을 남길지 정한다. 한 지표당 분당 한 줄을 넘기지 않는다. */
object ObservationThrottle {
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

interface IndicatorObservationRepository {
    /** 그 지표의 가장 늦은 observedAt 기록. */
    fun latest(indicatorId: String): IndicatorObservation?

    /** (indicatorId, observedAt)이 이미 있으면 아무것도 하지 않는다. */
    fun save(observation: IndicatorObservation)
}
