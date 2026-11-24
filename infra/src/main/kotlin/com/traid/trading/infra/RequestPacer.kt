package com.traid.trading.infra

import java.time.Duration

/**
 * 요청 시작 사이에 최소 간격을 두는 속도 조절기 (ADR-0020). 토스 호출 제한은 클라이언트(키) 하나에 걸리는데
 * app과 engine은 따로 뜬 프로그램이라서 각자의 문(`TossRateGate`)이 서로를 모른다.
 * 백테스트는 한 번에 수백 건을 부르므로 공유 문 위에 자기 속도를 한 번 더 둔다.
 * 시계와 잠자기는 시험에서 바꿔 끼울 수 있다(실제로 자지 않는다). 쓰는 스레드가 하나(백테스트 스레드)라서 동기화는 단순하다.
 */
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

    /** 요청 직전에 부른다. 지난 요청에서 간격이 안 지났으면 모자란 만큼 잔다. 인터럽트(백테스트 시간 초과)는 그대로 전해진다. */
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

        /** 초당 [perSecond]건에 해당하는 속도 조절기. 0 이하는 허용하지 않는다. */
        fun perSecond(perSecond: Double): RequestPacer {
            require(perSecond > 0) { "backtest candles per second must be positive" }
            return RequestPacer(Duration.ofNanos((1_000_000_000L / perSecond).toLong()))
        }
    }
}
