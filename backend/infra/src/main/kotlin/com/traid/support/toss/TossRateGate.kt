package com.traid.support.toss

import org.slf4j.LoggerFactory
import java.time.Duration

/** 토스가 429(호출 한도 초과)를 돌려준 뒤 쉬는 동안 보낸 호출. 요청은 나가지 않았다. */
class TossRateLimitedException(
    message: String,
) : IllegalStateException(message)

/**
 * 토스 호출 한도 하나(일봉이면 초당 20건)를 지키는 문. 모든 호출자가 같은 문을 지나므로 합쳐서 한도 아래로 간다.
 * - 호출 시작 사이에 최소 간격을 둔다(줄이 길면 기다린다).
 * - 429를 받으면 지수로 늘어나는 시간만큼(base, 2배, 4배 … max) 모든 호출을 요청 없이 실패시킨다. 성공하면 처음으로 돌아간다.
 */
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

    /** 호출 직전에 부른다. 쉬는 중이면 TossRateLimitedException, 아니면 자기 차례까지 기다린다. */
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

    /** 429를 받았을 때. 쉬는 시간을 두 배로 늘린다. */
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

/** 시세(15/s)와 차트(20/s) 한도 아래로 잡은 간격. 클라이언트 하나가 문을 하나씩 갖는다. */
class TossRateLimits(
    val candles: TossRateGate = TossRateGate("candles", Duration.ofMillis(67)), // 약 15/s
    val quotes: TossRateGate = TossRateGate("prices", Duration.ofMillis(100)), // 10/s
) {
    companion object {
        /** 테스트용: 기다리지 않는다. 429 쉬는 시간은 짧게 준다. */
        fun unlimited(backoffBase: Duration = Duration.ofMillis(50)) =
            TossRateLimits(
                TossRateGate("candles", Duration.ZERO, backoffBase, Duration.ofSeconds(5)),
                TossRateGate("prices", Duration.ZERO, backoffBase, Duration.ofSeconds(5)),
            )
    }
}
