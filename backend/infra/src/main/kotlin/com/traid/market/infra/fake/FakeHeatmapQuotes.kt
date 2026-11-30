package com.traid.market.infra.fake

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.market.query.HeatmapQuoteSource
import com.traid.market.query.QuoteSnapshot
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.DayOfWeek

@Component
@Profile("fake")
class FakeHeatmapQuotes(
    private val clock: Clock,
) : HeatmapQuoteSource {
    override fun quotes(
        market: Market,
        symbols: List<Symbol>,
    ): QuoteSnapshot {
        val status: SessionStatus =
            MarketSessions.status(market, clock.instant()) { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
        val rates =
            symbols
                .filter { Math.floorMod(it.value.hashCode(), MISSING_EVERY) != 0 }
                .associateWith { (Math.floorMod(it.value.hashCode(), SPREAD) - SPREAD / 2) / SCALE }
        return QuoteSnapshot(rates, status, clock.instant())
    }

    private companion object {
        const val MISSING_EVERY = 23
        const val SPREAD = 7001
        const val SCALE = SPREAD / 2 * 33.0
    }
}
