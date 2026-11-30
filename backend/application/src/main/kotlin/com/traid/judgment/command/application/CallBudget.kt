package com.traid.judgment.command.application

import com.traid.common.Market
import com.traid.common.zone
import java.time.Instant
import java.time.YearMonth

interface CallCounterStore {
    fun count(
        modelId: String,
        month: YearMonth,
    ): Int

    fun increment(
        modelId: String,
        month: YearMonth,
    )
}

/**
 * 호출 한도는 서울 기준 달마다 초기화된다.
 * 응답을 받았으면 오류·형식 오류여도 센다. 연결 거부·타임아웃처럼 응답을 못 받은 호출은 세지 않는다.
 * 판정은 스케줄러 스레드 하나에서만 돌아서 확인과 기록 사이에 다른 호출이 끼지 않는다.
 */
class CallBudget(
    private val limits: Map<String, Int>,
    private val store: CallCounterStore,
) {
    fun hasRemaining(
        modelId: String,
        now: Instant,
    ): Boolean {
        val limit = limits[modelId] ?: return true
        return store.count(modelId, monthOf(now)) < limit
    }

    fun record(
        modelId: String,
        now: Instant,
    ) {
        store.increment(modelId, monthOf(now))
    }

    private fun monthOf(now: Instant): YearMonth = YearMonth.from(now.atZone(Market.KR.zone()))
}
