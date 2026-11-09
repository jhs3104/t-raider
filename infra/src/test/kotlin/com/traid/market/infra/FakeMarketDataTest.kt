package com.traid.market.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.application.GlobalIndicatorBoardService
import com.traid.market.command.application.IndexBoardService
import com.traid.market.command.domain.IndexId
import com.traid.market.infra.fake.FakeGlobalIndicators
import com.traid.market.infra.fake.FakeMarketData
import com.traid.market.infra.fake.FakeMarketQuery
import com.traid.testsupport.MutableClock
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeMarketDataTest {
    private val clock = MutableClock(Instant.parse("2026-11-06T06:00:00Z"))
    private val data = FakeMarketData(clock)

    @Test
    fun boardShowsMockupNumbers() {
        val board = IndexBoardService(listOf(data), clock).board().associateBy { it.id }
        val sp = board.getValue(IndexId.SP500)
        assertEquals(0, BigDecimal("6712.8").compareTo(sp.value))
        assertEquals(0, BigDecimal("-42.5").compareTo(sp.change))
        assertEquals(0, BigDecimal("-0.0063").compareTo(sp.changeRate))
        assertEquals(0, BigDecimal("512.40").compareTo(board.getValue(IndexId.KOSPI200_NIGHT_FUTURES).value))
        assertEquals(0, BigDecimal("0.0084").compareTo(board.getValue(IndexId.KOSPI).changeRate))
        assertEquals(0, BigDecimal("22104.3").compareTo(board.getValue(IndexId.NASDAQ_COMPOSITE).value))
        assertTrue(board.values.all { it.configured })
    }

    @Test
    fun barsAreDeterministicForAnySymbol() {
        val q =
            FakeMarketQuery(
                IndexBoardService(listOf(data), clock),
                GlobalIndicatorBoardService(listOf(FakeGlobalIndicators(clock)), clock),
                clock,
            )
        val from = LocalDate.parse("2026-10-01")
        val to = LocalDate.parse("2026-10-31")
        val a = q.dailyBars(Symbol("005930"), Market.KR, from, to)
        assertTrue(a.isNotEmpty())
        assertEquals(a, q.dailyBars(Symbol("005930"), Market.KR, from, to))
        assertTrue(a.all { it.date in from..to && it.low <= it.close && it.close <= it.high })
        assertEquals(q.benchmarkDailyBars(Market.US, from, to), q.benchmarkDailyBars(Market.US, from, to))
        val page = q.instrumentCandlePage(Symbol("AAPL"), "1m", 30)
        val c = page.candles
        assertEquals(30, c.size)
        assertTrue(c.zipWithNext().all { (x, y) -> x.time < y.time })
        val older = q.instrumentCandlePage(Symbol("AAPL"), "1m", 30, page.nextBefore)
        assertTrue(older.candles.last().time < c.first().time)
    }

    @Test
    fun fakeGlobalIndicatorsAreDeterministicAndEndAtCurrentValue() {
        val q =
            FakeMarketQuery(
                IndexBoardService(listOf(data), clock),
                GlobalIndicatorBoardService(listOf(FakeGlobalIndicators(clock)), clock),
                clock,
            )
        val views = q.globalIndicators()
        assertEquals(16, views.size)
        assertTrue(views.all { it.configured && it.value != null && it.series.size > 1 })
        assertTrue(
            views.all { v ->
                v.series
                    .last()
                    .value
                    .compareTo(v.value) == 0
            },
        )
        assertEquals(views, q.globalIndicators())
    }
}
