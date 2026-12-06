package com.traid.trading.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.toss.TossCandle
import com.traid.support.toss.TossCandlePage
import com.traid.support.toss.TossClient
import com.traid.support.toss.TossExchangeRate
import com.traid.support.toss.TossPrice
import com.traid.testsupport.MutableClock
import com.traid.trading.command.application.Quote
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TossQuoteSourceTest {
    private val samsung = Symbol("005930")
    private val hynix = Symbol("000660")
    private val start = Instant.parse("2026-11-19T01:00:00Z")
    private val clock = MutableClock(start)

    private fun toss(enabled: Boolean = true): TossClient {
        val t = mockk<TossClient>()
        every { t.enabled } returns enabled
        return t
    }

    @Test
    fun withoutAKeyNothingIsCalledAndThereAreNoQuotes() {
        val t = toss(false)
        val q = TossQuoteSource(t, clock)
        assertNull(q.lastPrice(samsung, Market.KR))
        assertTrue(q.dailyCloses(samsung, Market.KR, LocalDate.of(2026, 11, 19), 5).isEmpty())
        assertEquals(false, q.enabled)
        verify(exactly = 0) { t.prices(any()) }
    }

    @Test
    fun pricesAreFetchedInOneBatchAndCachedBriefly() {
        val t = toss()
        every { t.prices(any()) } returns
            listOf(TossPrice("005930", null, BigDecimal("100"), "KRW"), TossPrice("000660", null, BigDecimal("200"), "KRW"))
        val q = TossQuoteSource(t, clock, trackedSymbols = { listOf(samsung, hynix) })
        assertEquals(BigDecimal("100"), q.lastPrice(samsung, Market.KR)!!.price)
        assertEquals(BigDecimal("200"), q.lastPrice(hynix, Market.KR)!!.price)
        verify(exactly = 1) { t.prices(any()) }
        clock.now = clock.now.plus(Duration.ofSeconds(6))
        q.lastPrice(samsung, Market.KR)
        verify(exactly = 2) { t.prices(any()) }
    }

    @Test
    fun aFailedFetchReturnsTheLastValueWithItsOldTimestamp() {
        val t = toss()
        every { t.prices(any()) } returns listOf(TossPrice("005930", null, BigDecimal("100"), "KRW"))
        val q = TossQuoteSource(t, clock)
        val first = q.lastPrice(samsung, Market.KR)!!
        every { t.prices(any()) } throws IllegalStateException("down")
        clock.now = clock.now.plus(Duration.ofSeconds(30))
        val second = q.lastPrice(samsung, Market.KR)!!
        assertEquals(first.price, second.price)
        assertEquals(first.at, second.at)
        assertEquals("IllegalStateException", q.lastError)
        assertEquals(start, q.lastPriceFetchAt)
    }

    @Test
    fun closesAreCutBeforeTheGivenDateAndSortedOldestFirst() {
        val t = toss()

        fun candle(
            date: String,
            close: String,
        ) = TossCandle(
            OffsetDateTime.parse("${date}T15:30:00+09:00"),
            BigDecimal(close),
            BigDecimal(close),
            BigDecimal(close),
            BigDecimal(close),
            BigDecimal.ONE,
            "KRW",
        )
        every { t.candles(samsung, "1d", any(), null) } returns
            TossCandlePage(
                listOf(candle("2026-11-19", "105"), candle("2026-11-18", "104"), candle("2026-11-17", "103"), candle("2026-11-16", "102")),
                null,
            )
        val q = TossQuoteSource(t, clock)
        val closes = q.dailyCloses(samsung, Market.KR, LocalDate.of(2026, 11, 19), 2)
        assertEquals(listOf(LocalDate.of(2026, 11, 17), LocalDate.of(2026, 11, 18)), closes.map { it.date })
        q.dailyCloses(samsung, Market.KR, LocalDate.of(2026, 11, 19), 2)
        verify(exactly = 1) { t.candles(samsung, "1d", any(), null) }
    }

    @Test
    fun dailyCandlesKeepOhlcvDropTheFormingBarAndAreCachedPerDay() {
        val t = toss()

        fun candle(
            date: String,
            close: String,
        ) = TossCandle(
            java.time.OffsetDateTime.parse("${date}T00:00:00+09:00"),
            BigDecimal(close),
            BigDecimal(close).add(BigDecimal.TEN),
            BigDecimal(close).subtract(BigDecimal.TEN),
            BigDecimal(close),
            BigDecimal("1234"),
            "KRW",
        )
        every { t.candles(samsung, "1d", any(), null) } returns
            TossCandlePage(listOf(candle("2026-11-19", "105"), candle("2026-11-18", "104"), candle("2026-11-17", "103")), null)
        val q = TossQuoteSource(t, clock)
        val bars = q.dailyCandles(samsung, Market.KR, LocalDate.of(2026, 11, 19), 5)
        assertEquals(listOf(LocalDate.of(2026, 11, 17), LocalDate.of(2026, 11, 18)), bars.map { it.date })
        assertEquals(BigDecimal("114"), bars.last().high)
        assertEquals(BigDecimal("94"), bars.last().low)
        assertEquals(BigDecimal("1234"), bars.last().volume)
        q.dailyCandles(samsung, Market.KR, LocalDate.of(2026, 11, 19), 5)
        verify(exactly = 1) { t.candles(samsung, "1d", any(), null) }
        assertTrue(TossQuoteSource(toss(false), clock).dailyCandles(samsung, Market.KR, LocalDate.of(2026, 11, 19), 5).isEmpty())
    }

    @Test
    fun usDailyBarsMapToTheNewYorkSessionDateInWinterAndSummer() {
        val t = toss()
        val aapl = Symbol("AAPL")

        // 토스 일봉의 timestamp는 그 시장 날짜의 자정이다: 뉴욕은 겨울 05:00Z, 서머타임 04:00Z(external-apis.md).
        fun candle(
            at: String,
            close: String,
        ): TossCandle {
            val c = BigDecimal(close)
            return TossCandle(OffsetDateTime.parse(at), c, c, c, c, BigDecimal.ONE, "USD")
        }
        every { t.candles(aapl, "1d", any(), null) } returns
            TossCandlePage(
                listOf(
                    candle("2026-12-03T05:00:00Z", "103"),
                    candle("2026-12-02T05:00:00Z", "102"),
                    candle("2026-07-02T04:00:00Z", "72"),
                    candle("2026-07-01T04:00:00Z", "71"),
                ),
                null,
            )
        val closes = TossQuoteSource(t, clock).dailyCloses(aapl, Market.US, LocalDate.of(2026, 12, 4), 4)
        assertEquals(
            listOf("2026-07-01" to "71", "2026-07-02" to "72", "2026-12-02" to "102", "2026-12-03" to "103"),
            closes.map { it.date.toString() to it.close.toPlainString() },
        )
    }

    @Test
    fun dailyBarRequestsStayWithinTheCandleLimit() {
        val t = toss()
        every { t.candles(samsung, "1d", any(), null) } returns TossCandlePage(emptyList(), null)
        val q = TossQuoteSource(t, clock)
        // candles의 count는 200까지다(external-apis.md).
        q.dailyCloses(samsung, Market.KR, LocalDate.of(2026, 11, 19), 250)
        q.dailyCandles(samsung, Market.KR, LocalDate.of(2026, 11, 19), 250)
        verify(exactly = 2) { t.candles(samsung, "1d", 200, null) }
        q.dailyCloses(samsung, Market.KR, LocalDate.of(2026, 11, 19), 20)
        verify(exactly = 1) { t.candles(samsung, "1d", 23, null) }
    }

    @Test
    fun cachedDailyCandlesOlderThanADayAreEvicted() {
        val t = toss()
        every { t.candles(samsung, "1d", any(), null) } returns TossCandlePage(emptyList(), null)
        every { t.candles(hynix, "1d", any(), null) } returns TossCandlePage(emptyList(), null)
        val q = TossQuoteSource(t, clock)

        @Suppress("UNCHECKED_CAST")
        fun cache() =
            TossQuoteSource::class.java
                .getDeclaredField("candlesCache")
                .also { it.isAccessible = true }
                .get(q) as MutableMap<*, *>
        q.dailyCandles(samsung, Market.KR, LocalDate.of(2026, 11, 19), 5)
        q.dailyCandles(hynix, Market.KR, LocalDate.of(2026, 11, 19), 5)
        assertEquals(2, cache().size)
        clock.now = clock.now.plus(Duration.ofDays(2))
        q.dailyCandles(samsung, Market.KR, LocalDate.of(2026, 11, 21), 5)
        assertEquals(1, cache().size, "entries from earlier days are dropped")
    }

    @Test
    fun exchangeRateCarriesItsTimestampAndFallsBackToTheLastValueThenTheIndicatorHistoryThenFails() {
        val t = toss()
        every { t.exchangeRate(any()) } returns TossExchangeRate(BigDecimal("1400"), null, null)
        val history = Quote(BigDecimal("1390"), start.minusSeconds(600))
        val q = TossQuoteSource(t, clock, fallbackFx = { history })
        assertEquals(Quote(BigDecimal("1400"), start), q.usdKrwQuote())
        every { t.exchangeRate(any()) } throws IllegalStateException("down")
        clock.now = clock.now.plus(Duration.ofMinutes(5))
        assertEquals(Quote(BigDecimal("1400"), start), q.usdKrwQuote())
        val fresh = TossQuoteSource(t, clock, fallbackFx = { history })
        assertEquals(history, fresh.usdKrwQuote())
        assertFailsWith<IllegalStateException> { TossQuoteSource(t, clock).usdKrwQuote() }
    }

    @Test
    fun theCalendarTreatsWeekendsAsClosedWithoutAKey() {
        val cal = TossTradingCalendar(null, clock)
        assertTrue(cal.isTradingDay(Market.KR, LocalDate.of(2026, 11, 19)))
        assertEquals(false, cal.isTradingDay(Market.KR, LocalDate.of(2026, 11, 21)))
        assertEquals(ZoneOffset.UTC, ZoneOffset.UTC)
    }
}
