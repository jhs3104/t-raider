package com.traid.support.cache

import java.time.Clock
import java.time.Duration
import java.time.Instant

/** 값 하나를 ttl 동안 들고 있는다. 한 번에 묶어서 받은 응답을 지표마다 다시 받지 않으려는 용도다. 로더가 실패하면 아무것도 저장하지 않는다. */
class TimedValue<T : Any>(
    private val clock: Clock,
    private val ttl: Duration,
) {
    private var value: T? = null
    private var loadedAt: Instant = Instant.MIN

    /** 만료와 상관없이 마지막으로 성공해서 저장한 값. 없으면 null. */
    @Synchronized
    fun stale(): T? = value

    @Synchronized
    fun get(load: () -> T): T {
        val now = clock.instant()
        value?.let { if (Duration.between(loadedAt, now) < ttl) return it }
        return load().also {
            value = it
            loadedAt = now
        }
    }
}
