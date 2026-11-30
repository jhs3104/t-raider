package com.traid.market.infra.client

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.support.toss.TossClient
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Clock

@Component
@Profile("!fake")
class TossIndexProvider(
    private val toss: TossClient,
    private val clock: Clock,
) : IndexQuoteProvider {
    private val sessions = TossSessionStatus(toss, clock)
    private val previousCloses = PreviousCloseCache(clock)

    override fun supports(id: IndexId) = id == IndexId.KOSPI

    override fun quote(id: IndexId): IndexQuote {
        if (!toss.enabled) return IndexQuote.unconfigured(id, "토스 키 미설정")
        val now = clock.instant()
        val today = MarketSessions.tradingDateOf(Market.KR, now)
        val price = toss.indicatorPrices(listOf(KOSPI_INDICATOR)).firstOrNull() ?: error("코스피 현재가 없음")
        val change = changeFrom(price.lastPrice, toss.indicatorPreviousClose(previousCloses, KOSPI_INDICATOR, price, today, 5))
        return IndexQuote(
            id = id,
            value = price.lastPrice,
            change = change.change,
            changeRate = change.rate,
            asOf = price.timestamp?.toInstant() ?: now,
            status = sessions.kr(),
            source = "토스증권",
            configured = true,
        )
    }
}
