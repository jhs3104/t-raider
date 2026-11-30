package com.traid.market.command.application

import java.time.Clock
import java.time.Duration
import java.time.Instant

internal class CachedBoard<T>(
    private val clock: Clock,
    private val ttl: Duration,
    private val build: () -> List<T>,
) {
    private var cached: List<T>? = null
    private var cachedAt: Instant = Instant.MIN

    @Synchronized
    fun get(): List<T> {
        val now = clock.instant()
        cached?.let { if (Duration.between(cachedAt, now) < ttl) return it }
        return build().also {
            cached = it
            cachedAt = now
        }
    }
}
