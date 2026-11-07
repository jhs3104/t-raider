package com.traid.market.infra

import com.traid.common.SessionStatus
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.IndexId
import com.traid.market.command.domain.IndexQuote
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

data class StoredNightTick(
    val contractCode: String,
    val price: BigDecimal,
    val change: BigDecimal,
    val changeRate: BigDecimal,
    val tradedAt: Instant,
)

fun interface NightFuturesTickReader {
    fun latest(): StoredNightTick?
}

/**
 * 코스피200 야간선물. 한투 웹소켓으로 받아 DB에 남긴 마지막 체결을 보여준다(재시작해도 남는다).
 * 장 상태는 KST 18:00~06:00이면 장중, 아니면 마감이다. KRX 휴장일은 다루지 않는다.
 */
@Component
@Profile("!fake")
@ConditionalOnExpression("'\${traid.kis.app-key:}' != '' and '\${traid.kis.app-secret:}' != ''")
class KisNightFuturesProvider(
    private val ticks: NightFuturesTickReader,
    private val clock: Clock,
) : IndexQuoteProvider {
    override fun supports(id: IndexId) = id == IndexId.KOSPI200_NIGHT_FUTURES

    override fun quote(id: IndexId): IndexQuote {
        val tick = ticks.latest()
        return IndexQuote(
            id = id,
            value = tick?.price,
            change = tick?.change,
            changeRate = tick?.changeRate,
            asOf = tick?.tradedAt,
            status = status(),
            source = SOURCE,
            configured = true,
        )
    }

    private fun status(): SessionStatus {
        val time = clock.instant().atZone(KST).toLocalTime()
        return if (time >= OPEN || time < CLOSE) SessionStatus.OPEN else SessionStatus.CLOSED
    }

    private companion object {
        const val SOURCE = "한국투자증권 (실시간)"
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val OPEN: LocalTime = LocalTime.of(18, 0)
        val CLOSE: LocalTime = LocalTime.of(6, 0)
    }
}
