package com.traid.market.command.domain.repository

import com.traid.market.command.domain.entity.IndicatorObservation

interface IndicatorObservationRepository {
    fun latest(indicatorId: String): IndicatorObservation?

    fun save(observation: IndicatorObservation)
}
