package com.traid.market.command.application

import com.traid.market.command.domain.entity.IndicatorObservation
import com.traid.market.command.domain.repository.IndicatorObservationRepository
import com.traid.market.command.domain.service.ObservationThrottleService
import org.slf4j.LoggerFactory

/** 보드가 새로 읽은 값을 지표 이력으로 넘기는 포트. */
fun interface IndicatorObservationRecorder {
    fun record(observations: List<IndicatorObservation>)

    companion object {
        val NONE = IndicatorObservationRecorder { }
    }
}

/** 직전 기록과 견주어 값이나 시각이 바뀌고 1분 이상 지난 것만 저장한다. 한 건이 실패해도 나머지는 계속 한다. */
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

/** 기록이 어떻게 실패하든 호출한 보드는 계속 간다. */
internal fun IndicatorObservationRecorder.recordSafely(observations: List<IndicatorObservation>) {
    if (observations.isEmpty()) return
    try {
        record(observations)
    } catch (e: Exception) {
        LoggerFactory.getLogger(IndicatorObservationRecorder::class.java).warn("지표 이력 기록 실패 ({})", e.javaClass.simpleName)
    }
}
