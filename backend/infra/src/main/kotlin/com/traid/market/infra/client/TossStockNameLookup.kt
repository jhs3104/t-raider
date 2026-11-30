package com.traid.market.infra.client

import com.traid.common.Symbol
import com.traid.market.query.StockNameLookup
import com.traid.support.toss.TossClient
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * 종목 마스터에 없는 종목(예: 뉴욕·아멕스 티커)의 이름을 토스 `GET /api/v1/stocks`로 묶음 조회한다.
 * 결과는 메모리에 [ttl] 동안 두고, 못 찾은 종목도 같은 시간 동안 다시 묻지 않는다.
 * 토스 호출이 실패하면 [failureCooldown] 동안 호출을 건너뛰고 빈 결과를 준다(화면은 코드를 보인다).
 * 키가 비어 있으면 요청을 보내지 않는다.
 */
class TossStockNameLookup(
    private val toss: TossClient,
    private val clock: Clock,
    private val ttl: Duration = Duration.ofHours(6),
    private val failureCooldown: Duration = Duration.ofMinutes(1),
) : StockNameLookup {
    private class Entry(
        val name: String?,
        val expiresAt: Instant,
    )

    private val log = LoggerFactory.getLogger(TossStockNameLookup::class.java)
    private val cache = ConcurrentHashMap<Symbol, Entry>()

    @Volatile private var retryAfter: Instant = Instant.MIN

    override fun lookup(symbols: Collection<Symbol>): Map<Symbol, String> {
        if (!toss.enabled || symbols.isEmpty()) return emptyMap()
        val now = clock.instant()
        val wanted = symbols.distinct()
        val missing = wanted.filter { cache[it]?.expiresAt?.isAfter(now) != true }
        if (missing.isNotEmpty() && !now.isBefore(retryAfter)) fetch(missing, now)
        return wanted.mapNotNull { s -> cache[s]?.takeIf { it.expiresAt.isAfter(now) }?.name?.let { s to it } }.toMap()
    }

    private fun fetch(
        missing: List<Symbol>,
        now: Instant,
    ) {
        try {
            for (batch in missing.chunked(BATCH)) {
                val found = toss.stocks(batch).filter { it.name.isNotBlank() }.associate { it.symbol to it.name }
                val expires = now.plus(ttl)
                batch.forEach { cache[it] = Entry(found[it.value], expires) }
            }
        } catch (e: Exception) {
            retryAfter = now.plus(failureCooldown)
            log.warn("Toss stock name lookup failed: {}", e.javaClass.simpleName)
        }
    }

    private companion object {
        const val BATCH = 100
    }
}
