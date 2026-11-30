package com.traid.market.command.domain.repository

import com.traid.market.command.domain.entity.IndicatorObservation

interface IndicatorObservationRepository {
    /** 그 지표의 가장 늦은 observedAt 기록. */
    fun latest(indicatorId: String): IndicatorObservation?

    /** (indicatorId, observedAt)이 이미 있으면 아무것도 하지 않는다. */
    fun save(observation: IndicatorObservation)
}
