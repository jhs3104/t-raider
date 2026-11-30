package com.traid.market.infra.fake

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.market.command.application.GlobalIndicatorBoardUseCase
import com.traid.market.command.application.IndexBoardUseCase
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.market.infra.query.toView
import com.traid.market.query.CandlePageView
import com.traid.market.query.CandleView
import com.traid.market.query.DailyBarView
import com.traid.market.query.MarketQuery
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.sin

/** fake 프로필용 지수판. 시안의 숫자를 그대로 낸다. */
@Component
@Profile("fake")
class FakeMarketData(
    private val clock: Clock,
) : IndexQuoteProvider {
    private class Sample(
        val value: String,
        val change: String,
        val rate: String,
    )

    override fun supports(id: IndexId) = true

    override fun quote(id: IndexId): IndexQuote {
        val s = SAMPLES.getValue(id)
        val now = clock.instant()
        val status =
            when (id) {
                IndexId.KOSPI -> MarketSessions.status(Market.KR, now) { it.dayOfWeek !in WEEKEND }
                IndexId.KOSPI200_NIGHT_FUTURES -> null
                else -> SessionStatus.CLOSED
            }
        return IndexQuote(id, BigDecimal(s.value), BigDecimal(s.change), BigDecimal(s.rate), now, status, "시안 데이터", true)
    }

    private companion object {
        val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val SAMPLES =
            mapOf(
                IndexId.NASDAQ_COMPOSITE to Sample("22104.3", "-251.2", "-0.0112"),
                IndexId.SP500 to Sample("6712.8", "-42.5", "-0.0063"),
                IndexId.NASDAQ100 to Sample("24880.1", "-302.0", "-0.0120"),
                IndexId.KOSPI200_NIGHT_FUTURES to Sample("512.40", "-2.10", "-0.0041"),
                IndexId.KOSPI to Sample("3981.6", "33.2", "0.0084"),
            )
    }
}

/** fake 프로필용 시세 조회. 종목과 날짜로 정해지는 결정적 봉을 만든다(평가·차트 화면 확인용). */
@Component
@Profile("fake")
class FakeMarketQuery(
    private val board: IndexBoardUseCase,
    private val globalBoard: GlobalIndicatorBoardUseCase,
    private val clock: Clock,
) : MarketQuery {
    override fun indexBoard() = board.board().map { it.toView() }

    override fun globalIndicators() = globalBoard.board().map { it.toView() }

    override fun dailyBars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ) = bars(symbol.value, from, to)

    override fun benchmarkDailyBars(
        market: Market,
        from: LocalDate,
        to: LocalDate,
        exchange: Exchange?,
    ) = bars("BENCHMARK-${exchange ?: market}", from, to)

    /** 가짜 봉은 과거로 끝없이 이어진다. nextBefore는 이 쪽의 가장 오래된 봉 시각이다. */
    override fun instrumentCandlePage(
        symbol: Symbol,
        interval: String,
        count: Int,
        before: java.time.Instant?,
    ): CandlePageView {
        val n = count.coerceIn(1, 200)
        val step = if (interval == "1d") 86_400L else 60L
        val newest = (before?.epochSecond?.let { it - 1 } ?: clock.instant().epochSecond) / step * step
        val candles =
            (n - 1 downTo 0).map { back ->
                val t = newest - back * step
                val bar = bar(symbol.value, t / step)
                CandleView(java.time.Instant.ofEpochSecond(t), bar.open, bar.high, bar.low, bar.close, bar.volume)
            }
        return CandlePageView(candles, candles.first().time)
    }

    private fun bars(
        key: String,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBarView> =
        generateSequence(from) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .filter { it.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }
            .map { d ->
                val b = bar(key, d.toEpochDay())
                DailyBarView(d, b.open, b.high, b.low, b.close, b.volume)
            }.toList()

    private class Raw(
        val open: BigDecimal,
        val high: BigDecimal,
        val low: BigDecimal,
        val close: BigDecimal,
        val volume: BigDecimal,
    )

    private fun bar(
        key: String,
        index: Long,
    ): Raw {
        val seed = abs(key.hashCode().toLong()) % 1000
        val base = 10_000.0 + seed * 50

        fun level(i: Long) = base * (1 + 0.04 * sin((i + seed) / 7.0) + 0.01 * sin((i + seed) / 2.3))
        val open = level(index - 1)
        val close = level(index)
        val high = maxOf(open, close) * 1.004
        val low = minOf(open, close) * 0.996

        fun d(v: Double) = BigDecimal(v).setScale(2, RoundingMode.HALF_UP)
        return Raw(d(open), d(high), d(low), d(close), BigDecimal(100_000 + (seed * 37 + index * 11) % 50_000))
    }
}
