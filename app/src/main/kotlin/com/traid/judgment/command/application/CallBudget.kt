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

/**
 * 달마다(서울 기준) 초기화되는 모델별 호출 한도.
 * 호출 전에 hasRemaining으로 남은 한도를 보고, 모델 서버가 응답한 뒤에 record로 센다.
 * 응답이 오류이거나 형식이 틀려도 응답을 받았으면 센다. 연결 거부·타임아웃처럼 응답을 못 받은 호출은 세지 않는다.
 * 판정은 스케줄러 스레드 하나에서만 돌기 때문에 확인과 기록 사이에 다른 호출이 끼지 않는다.
 */
class CallBudget(
    private val limits: Map<String, Int>,
    private val store: CallCounterStore,
    private val clock: Clock = Clock.systemUTC(),
) {
    fun hasRemaining(
        modelId: String,
        now: Instant = clock.instant(),
    ): Boolean {
        val limit = limits[modelId] ?: return true
        return store.count(modelId, monthOf(now)) < limit
    }

    fun record(
        modelId: String,
        now: Instant = clock.instant(),
    ) {
        store.increment(modelId, monthOf(now))
    }

    private fun monthOf(now: Instant): YearMonth = YearMonth.from(now.atZone(SEOUL))

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
