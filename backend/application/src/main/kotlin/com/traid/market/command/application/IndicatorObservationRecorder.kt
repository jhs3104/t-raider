package com.traid.market.command.application

import com.traid.market.command.domain.entity.IndicatorObservation
import com.traid.market.command.domain.repository.IndicatorObservationRepository
import com.traid.market.command.domain.service.ObservationThrottleService
import org.slf4j.LoggerFactory

fun interface IndicatorObservationRecorder {
    fun record(observations: List<IndicatorObservation>)

    companion object {
        val NONE = IndicatorObservationRecorder { }
    }
}

class ThrottledIndicatorRecorder(
    private val repository: IndicatorObservationRepository,
) : IndicatorObservationRecorder {
    private val log = LoggerFactory.getLogger(ThrottledIndicatorRecorder::class.java)

    override fun record(observations: List<IndicatorObservation>) {
        for (o in observations) {
            try {
                if (ObservationThrottleService.shouldRecord(repository.latest(o.indicatorId), o)) repository.save(o)
            } catch (e: Exception) {
                log.warn("지표 이력 기록 실패: {} ({})", o.indicatorId, e.javaClass.simpleName)
            }
        }
    }
}

internal fun IndicatorObservationRecorder.recordSafely(observations: List<IndicatorObservation>) {
    if (observations.isEmpty()) return
    try {
        record(observations)
    } catch (e: Exception) {
        LoggerFactory.getLogger(IndicatorObservationRecorder::class.java).warn("지표 이력 기록 실패 ({})", e.javaClass.simpleName)
    }
}
