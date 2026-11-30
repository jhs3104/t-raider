package com.traid.market.infra.query

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.application.GlobalIndicatorBoardUseCase
import com.traid.market.command.application.IndexBoardUseCase
import com.traid.market.command.domain.vo.DailyBar
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.market.infra.client.FredIndexProvider
import com.traid.market.infra.client.TossPriceHistory
import com.traid.market.query.CandlePageView
import com.traid.market.query.CandleView
import com.traid.market.query.DailyBarView
import com.traid.market.query.GlobalIndicatorView
import com.traid.market.query.IndexQuoteView
import com.traid.market.query.MarketQuery
import com.traid.market.query.SeriesPointView
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Component
@Profile("!fake")
class MarketQueryAdapter(
    private val board: IndexBoardUseCase,
    private val globalBoard: GlobalIndicatorBoardUseCase,
    private val history: TossPriceHistory,
    private val fred: FredIndexProvider,
) : MarketQuery {
    override fun indexBoard() = board.board().map { it.toView() }

    override fun globalIndicators() = globalBoard.board().map { it.toView() }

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
        exchange: Exchange?,
    ) = when (market) {
        Market.KR -> if (exchange == Exchange.KOSDAQ) history.kosdaqBars(from, to) else history.kospiBars(from, to)
        Market.US -> fred.benchmarkBars(from, to)
    }.map { it.toView() }

    override fun instrumentCandlePage(
        symbol: Symbol,
        interval: String,
        count: Int,
        before: Instant?,
    ): CandlePageView {
        val page = history.candlePage(symbol, interval, count, before?.atOffset(TOSS_OFFSET))
        return CandlePageView(
            page.candles.map { CandleView(it.timestamp.toInstant(), it.open, it.high, it.low, it.close, it.volume) },
            page.nextBefore?.toInstant(),
        )
    }

    private companion object {
        /** 토스가 돌려주는 시각과 같은 오프셋(+09:00)으로 보낸다. */
        val TOSS_OFFSET: ZoneOffset = ZoneOffset.ofHours(9)
    }
}

internal fun IndexQuote.toView() = IndexQuoteView(id.name, id.label, value, change, changeRate, asOf, status, source, configured)

internal fun DailyBar.toView() = DailyBarView(date, open, high, low, close, volume)

internal fun GlobalIndicatorSnapshot.toView() =
    GlobalIndicatorView(
        id = id.name,
        label = id.label,
        group = id.group.name,
        groupLabel = id.group.label,
        unit = id.unit,
        note = displayNote(),
        value = value,
        change = change,
        changeRate = changeRate,
        asOf = asOf,
        granularity = granularity.name,
        series = series.map { SeriesPointView(it.time, it.value) },
        source = source,
        configured = configured,
        status = status?.name,
        statusLabel = status?.label,
    )
