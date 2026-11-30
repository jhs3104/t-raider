package com.traid.trading.infra.adapter

import java.time.Duration

/** ADR-0020: 토스 호출 제한은 키 하나에 걸리는데 app과 engine의 TossRateGate는 서로를 모른다. 백테스트는 그 위에 자기 속도를 한 번 더 둔다. */
class RequestPacer(
    minInterval: Duration,
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleepNanos: (Long) -> Unit = { n -> Thread.sleep(n / NANOS_PER_MILLI, (n % NANOS_PER_MILLI).toInt()) },
) {
    private val interval = minInterval.toNanos()
    private var nextAt: Long? = null

    init {
        require(interval >= 0) { "minInterval" }
    }

    @Synchronized
    fun acquire() {
        val now = nanoTime()
        val at = maxOf(now, nextAt ?: now)
        nextAt = at + interval
        val wait = at - now
        if (wait > 0) sleepNanos(wait)
    }

    companion object {
        const val NANOS_PER_MILLI = 1_000_000L

        /** ADR-0020: 이 이상이면 app과 engine의 합이 토스 한도(20/s)를 넘을 수 있다. */
        const val MAX_PER_SECOND = 5.0

        fun perSecond(perSecond: Double): RequestPacer {
            require(perSecond > 0 && perSecond < MAX_PER_SECOND) {
                "traid.backtest.candles-per-second must be greater than 0 and less than $MAX_PER_SECOND"
            }
            return RequestPacer(Duration.ofNanos((1_000_000_000L / perSecond).toLong()))
        }
    }
}
