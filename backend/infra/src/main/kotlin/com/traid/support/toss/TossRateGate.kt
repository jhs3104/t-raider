package com.traid.support.toss

import org.slf4j.LoggerFactory
import java.time.Duration

class TossRateLimitedException(
    message: String,
) : IllegalStateException(message)

/** 429를 받으면 쉬는 동안 모든 호출을 요청 없이 실패시킨다. 쉬는 시간은 2배씩 늘고 성공하면 처음으로 돌아간다. */
class TossRateGate(
    private val name: String,
    private val minInterval: Duration,
    private val backoffBase: Duration = Duration.ofSeconds(1),
    private val backoffMax: Duration = Duration.ofMinutes(2),
) {
    private val log = LoggerFactory.getLogger(TossRateGate::class.java)
    private var nextAt = 0L
    private var pausedUntil = 0L
    private var strikes = 0

    fun acquire() {
        val wait: Long
        synchronized(this) {
            val now = System.nanoTime()
            if (now - pausedUntil < 0) throw TossRateLimitedException("토스 호출 한도 초과로 쉬는 중: $name")
            val at = maxOf(now, nextAt)
            nextAt = at + minInterval.toNanos()
            wait = at - now
        }
        if (wait > 0) Thread.sleep(wait / NANOS_PER_MILLI, (wait % NANOS_PER_MILLI).toInt())
    }

    @Synchronized
    fun rateLimited() {
        val backoff = minOf(backoffBase.toNanos() shl minOf(strikes, MAX_SHIFT), backoffMax.toNanos())
        strikes += 1
        pausedUntil = System.nanoTime() + backoff
        log.warn("Toss rate limit (429) on {}; pausing {} ms (strike {})", name, backoff / NANOS_PER_MILLI, strikes)
    }

    @Synchronized
    fun succeeded() {
        strikes = 0
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        const val MAX_SHIFT = 20
    }
}

class TossRateLimits(
    val candles: TossRateGate = TossRateGate("candles", Duration.ofMillis(67)), // 약 15/s
    val quotes: TossRateGate = TossRateGate("prices", Duration.ofMillis(100)), // 10/s
) {
    companion object {
        fun unlimited(backoffBase: Duration = Duration.ofMillis(50)) =
            TossRateLimits(
                TossRateGate("candles", Duration.ZERO, backoffBase, Duration.ofSeconds(5)),
                TossRateGate("prices", Duration.ZERO, backoffBase, Duration.ofSeconds(5)),
            )
    }
}
