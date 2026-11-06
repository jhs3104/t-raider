package com.traid.market.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.application.IndexBoardService
import com.traid.market.command.domain.DailyBar
import com.traid.market.command.domain.IndexQuote
import com.traid.market.query.CandleView
import com.traid.market.query.DailyBarView
import com.traid.market.query.IndexQuoteView
import com.traid.market.query.MarketQuery
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.LocalDate

@Component
@Profile("!fake")
class MarketQueryAdapter(
    private val board: IndexBoardService,
    private val history: TossPriceHistory,
    private val fred: FredIndexProvider,
) : MarketQuery {
    override fun indexBoard() = board.board().map { it.toView() }

    override fun dailyBars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ) = history.dailyBars(symbol, market, from, to).map { it.toView() }

    override fun benchmarkDailyBars(
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ) = when (market) {
        Market.KR -> history.kospiBars(from, to)
        Market.US -> fred.benchmarkBars(from, to)
    }.map { it.toView() }

    override fun instrumentCandles(
        symbol: Symbol,
        interval: String,
        count: Int,
    ) = history.candles(symbol, interval, count).map {
        CandleView(it.timestamp.toInstant(), it.open, it.high, it.low, it.close, it.volume)
    }
}

internal fun IndexQuote.toView() = IndexQuoteView(id.name, id.label, value, change, changeRate, asOf, status, source, configured)

internal fun DailyBar.toView() = DailyBarView(date, open, high, low, close, volume)
