package com.traid.market.infra.persistence

import com.traid.market.infra.NightFuturesTickReader
import com.traid.market.infra.StoredNightTick
import com.traid.support.kis.NightFuturesTick
import com.traid.support.kis.NightFuturesTickSink
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** 계약마다 마지막 체결 한 줄을 덮어쓴다. 스트림이 쓰고 제공자가 읽는다. */
@Component
@Transactional
class NightFuturesTickStore(
    private val jpa: NightFuturesTickJpaRepository,
) : NightFuturesTickSink,
    NightFuturesTickReader {
    override fun accept(
        tick: NightFuturesTick,
        receivedAt: Instant,
    ) {
        val tradedAt = tradedInstant(tick, receivedAt)
        val row = jpa.findById(tick.code).orElse(null)
        if (row == null) {
            jpa.save(NightFuturesTickEntity(tick.code, tick.price, tick.change, tick.changeRate, tradedAt, receivedAt))
        } else {
            row.price = tick.price
            row.change = tick.change
            row.changeRate = tick.changeRate
            row.tradedAt = tradedAt
            row.receivedAt = receivedAt
        }
    }

    @Transactional(readOnly = true)
    override fun latest(): StoredNightTick? =
        jpa.findFirstByOrderByReceivedAtDesc()?.let { StoredNightTick(it.contractCode, it.price, it.change, it.changeRate, it.tradedAt) }

    /** 체결 시각은 시분초뿐이라 받은 시각의 KST 날짜를 붙이고, 그게 미래면(자정 직전 체결) 전날로 본다. */
    private fun tradedInstant(
        tick: NightFuturesTick,
        receivedAt: Instant,
    ): Instant {
        val candidate =
            receivedAt
                .atZone(KST)
                .toLocalDate()
                .atTime(tick.tradedAt)
                .atZone(KST)
                .toInstant()
        return if (candidate.isAfter(receivedAt.plus(FUTURE_TOLERANCE))) candidate.minus(Duration.ofDays(1)) else candidate
    }

    private companion object {
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val FUTURE_TOLERANCE: Duration = Duration.ofMinutes(5)
    }
}
