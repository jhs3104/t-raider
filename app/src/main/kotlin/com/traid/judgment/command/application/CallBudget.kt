package com.traid.judgment.command.application

import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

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

/** 달마다 초기화되는 모델별 호출 한도. 실패한 호출도 비용이므로 호출 전에 센다. */
class CallBudget(
    private val limits: Map<String, Int>,
    private val store: CallCounterStore,
    private val clock: Clock = Clock.systemUTC(),
) {
    fun tryConsume(
        modelId: String,
        now: Instant = clock.instant(),
    ): Boolean {
        val limit = limits[modelId] ?: return true
        val month = YearMonth.from(now.atZone(SEOUL))
        if (store.count(modelId, month) >= limit) return false
        store.increment(modelId, month)
        return true
    }

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
