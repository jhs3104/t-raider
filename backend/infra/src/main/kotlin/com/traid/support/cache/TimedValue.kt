package com.traid.support.cache

import java.time.Clock
import java.time.Duration
import java.time.Instant

class TimedValue<T : Any>(
    private val clock: Clock,
    private val ttl: Duration,
) {
    private var value: T? = null
    private var loadedAt: Instant = Instant.MIN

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
