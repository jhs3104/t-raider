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
        verify(exactly = 1) { t.prices(any()) } // 한 번에 받았다
        clock.now = clock.now.plus(Duration.ofSeconds(6))
        q.lastPrice(samsung, Market.KR)
        verify(exactly = 2) { t.prices(any()) } // 캐시가 지났다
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
        assertEquals(first.at, second.at) // 낡은 값은 낡았다고 드러난다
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
        // 2026-11-19(오늘, 진행 중)은 빠진다.
        val bars = q.dailyCandles(samsung, Market.KR, LocalDate.of(2026, 11, 19), 5)
        assertEquals(listOf(LocalDate.of(2026, 11, 17), LocalDate.of(2026, 11, 18)), bars.map { it.date })
        assertEquals(BigDecimal("114"), bars.last().high)
        assertEquals(BigDecimal("94"), bars.last().low)
        assertEquals(BigDecimal("1234"), bars.last().volume)
        q.dailyCandles(samsung, Market.KR, LocalDate.of(2026, 11, 19), 5)
        verify(exactly = 1) { t.candles(samsung, "1d", any(), null) }
        // 키가 없으면 빈 목록이고 아무것도 부르지 않는다.
        assertTrue(TossQuoteSource(toss(false), clock).dailyCandles(samsung, Market.KR, LocalDate.of(2026, 11, 19), 5).isEmpty())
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
        // 마지막 값은 받은 시각 그대로라서 5분 묵었다고 드러난다.
        assertEquals(Quote(BigDecimal("1400"), start), q.usdKrwQuote())
        val fresh = TossQuoteSource(t, clock, fallbackFx = { history })
        assertEquals(history, fresh.usdKrwQuote()) // 지표 이력은 그 기록의 시각을 그대로 담는다
        assertFailsWith<IllegalStateException> { TossQuoteSource(t, clock).usdKrwQuote() }
    }

    @Test
    fun theCalendarTreatsWeekendsAsClosedWithoutAKey() {
        val cal = TossTradingCalendar(null, clock)
        assertTrue(cal.isTradingDay(Market.KR, LocalDate.of(2026, 11, 19))) // 목요일
        assertEquals(false, cal.isTradingDay(Market.KR, LocalDate.of(2026, 11, 21))) // 토요일
        assertEquals(ZoneOffset.UTC, ZoneOffset.UTC)
    }
}
