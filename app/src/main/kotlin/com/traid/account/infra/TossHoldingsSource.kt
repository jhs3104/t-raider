package com.traid.account.infra

import com.traid.account.command.application.HoldingsSource
import com.traid.account.query.HoldingView
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.toss.TossClient
import com.traid.support.toss.TossHolding
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.MathContext
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 토스 보유 종목. 첫 BROKERAGE 계좌(없으면 첫 계좌)의 accountSeq를 캐시하고, 결과는 5분 캐시한다.
 * 토스가 꺼져 있으면 빈 목록이다. 호출이 실패하면 직전 결과(없으면 빈 목록)를 낸다.
 */
@Component
@Profile("!fake")
class TossHoldingsSource(
    private val toss: TossClient,
    private val clock: Clock,
) : HoldingsSource {
    private val log = LoggerFactory.getLogger(javaClass)
    private var accountSeq: Long? = null
    private var cached: List<HoldingView> = emptyList()
    private var fetchedAt: Instant? = null

    override val enabled: Boolean get() = toss.enabled

    @Synchronized
    override fun holdings(): List<HoldingView> {
        if (!enabled) return emptyList()
        val now = clock.instant()
        val at = fetchedAt
        if (at != null && Duration.between(at, now) < TTL) return cached
        return try {
            cached = fetch()
            fetchedAt = now
            cached
        } catch (e: RuntimeException) {
            log.warn("보유 종목 조회 실패: {}", e.message)
            cached
        }
    }

    private fun fetch(): List<HoldingView> {
        val seq = accountSeq ?: pickAccount() ?: return emptyList()
        return toss.holdings(seq).items.mapNotNull { it.toView() }
    }

    private fun pickAccount(): Long? {
        val accounts = toss.accounts()
        val chosen = accounts.firstOrNull { it.accountType == BROKERAGE } ?: accounts.firstOrNull()
        return chosen?.accountSeq?.also { accountSeq = it }
    }

    private fun TossHolding.toView(): HoldingView? {
        val m = marketCountry?.let { c -> Market.entries.firstOrNull { it.name == c.uppercase() } }
        val s = runCatching { Symbol(symbol) }.getOrNull()
        if (m == null || s == null) {
            log.warn("보유 종목을 건너뛴다: 시장 또는 종목 코드를 알 수 없음")
            return null
        }
        val avg = averagePurchasePrice ?: BigDecimal.ZERO
        val last = lastPrice ?: avg
        val rate = if (avg.signum() == 0) BigDecimal.ZERO else (last - avg).divide(avg, MathContext.DECIMAL64)
        return HoldingView(s, m, name, quantity, avg, last, rate)
    }

    private companion object {
        const val BROKERAGE = "BROKERAGE"
        val TTL: Duration = Duration.ofMinutes(5)
    }
}
