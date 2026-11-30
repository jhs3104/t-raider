package com.traid.account.infra.client

import com.traid.account.command.application.HoldingsSource
import com.traid.account.query.HoldingView
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.cache.TimedValue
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

@Component
@Profile("!fake")
class TossHoldingsSource(
    private val toss: TossClient,
    private val clock: Clock,
) : HoldingsSource {
    private val log = LoggerFactory.getLogger(javaClass)
    private var accountSeq: Long? = null
    private val cache = TimedValue<List<HoldingView>>(clock, TTL)
    private var failedAt: Instant? = null
    private val reportedCountries = mutableSetOf<String>()

    @Synchronized
    override fun holdings(): List<HoldingView> {
        if (!toss.enabled) return emptyList()
        val now = clock.instant()
        val last = cache.stale() ?: emptyList()
        failedAt?.let { if (Duration.between(it, now) < RETRY_AFTER_FAILURE) return last }
        return try {
            cache.get { fetch() }.also { failedAt = null }
        } catch (e: RuntimeException) {
            failedAt = now
            log.warn("보유 종목 조회 실패: {}", e.message)
            last
        }
    }

    private fun fetch(): List<HoldingView> {
        val seq = accountSeq ?: pickAccount() ?: return emptyList()
        return toss.holdings(seq).mapNotNull { it.toView() }
    }

    private fun pickAccount(): Long? {
        val accounts = toss.accounts()
        val chosen = accounts.firstOrNull { it.accountType == BROKERAGE } ?: accounts.firstOrNull()
        return chosen?.accountSeq?.also { accountSeq = it }
    }

    private fun TossHolding.toView(): HoldingView? {
        val s = runCatching { Symbol(symbol) }.getOrNull()
        if (s == null) {
            log.warn("보유 종목을 건너뛴다: 종목 코드를 알 수 없음")
            return null
        }
        if (countryOf(marketCountry) == null) reportUnknownCountry(marketCountry)
        val m = marketOf(marketCountry, currency, symbol)
        val avg = averagePurchasePrice ?: BigDecimal.ZERO
        val last = lastPrice ?: avg
        val rate = if (avg.signum() == 0) BigDecimal.ZERO else (last - avg).divide(avg, MathContext.DECIMAL64)
        return HoldingView(s, m, name, quantity, avg, last, rate)
    }

    private fun reportUnknownCountry(raw: String?) {
        val shown = raw?.trim()?.take(COUNTRY_LOG_MAX) ?: "(없음)"
        if (reportedCountries.add(shown)) {
            log.warn("토스 보유 종목의 marketCountry '{}'를 모른다. 통화, 그다음 종목 코드 모양으로 시장을 정한다", shown)
        }
    }

    companion object {
        private const val BROKERAGE = "BROKERAGE"
        private const val COUNTRY_LOG_MAX = 20
        private val TTL: Duration = Duration.ofMinutes(5)
        private val RETRY_AFTER_FAILURE: Duration = Duration.ofSeconds(30)
        private val KR_COUNTRY = setOf("KR", "KOR", "KOREA")
        private val US_COUNTRY = setOf("US", "USA")

        private fun countryOf(raw: String?): Market? =
            when (raw?.trim()?.uppercase()) {
                in KR_COUNTRY -> Market.KR
                in US_COUNTRY -> Market.US
                else -> null
            }

        internal fun marketOf(
            marketCountry: String?,
            currency: String?,
            symbol: String,
        ): Market =
            countryOf(marketCountry)
                ?: when (currency?.trim()?.uppercase()) {
                    "KRW" -> Market.KR
                    "USD" -> Market.US
                    else -> Market.inferFrom(symbol)
                }
    }
}
