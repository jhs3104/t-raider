package com.traid.trading.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.toss.TossCandle
import com.traid.support.toss.TossCandlePage
import com.traid.support.toss.TossClient
import com.traid.testsupport.MutableClock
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
import kotlin.test.assertTrue

/** 엔진의 시장 추세 관문(ADR-0035 2단계)이 읽는 지수 종가. 토스는 mockk로만 부른다. */
class TossIndexClosesTest {
    private val clock = MutableClock(Instant.parse("2026-11-19T01:00:00Z"))

    private fun toss(enabled: Boolean = true): TossClient {
        val t = mockk<TossClient>()
        every { t.enabled } returns enabled
        return t
    }

    // 실제 응답처럼 그 시장 자정을 UTC로 찍는다(국내 15:00Z 전날, 미국 겨울 05:00Z). 최신 봉부터 온다.
    private fun page(
        market: Market,
        days: List<LocalDate>,
    ): TossCandlePage =
        TossCandlePage(
            days.sortedDescending().map { d ->
                val stamp =
                    when (market) {
                        Market.KR -> d.minusDays(1).atTime(15, 0).atOffset(ZoneOffset.UTC)
                        Market.US -> d.atTime(5, 0).atOffset(ZoneOffset.UTC)
                    }
                val v = BigDecimal(d.dayOfMonth)
                TossCandle(stamp, v, v, v, v, BigDecimal.ONE, null)
            },
            null as OffsetDateTime?,
        )

    private val days = (1..18).map { LocalDate.of(2026, 11, it) }

    @Test
    fun krReadsTheKospiIndicatorAndUsReadsSpyBothCutBeforeTheGivenDate() {
        val t = toss()
        every { t.indicatorCandles("KOSPI", "1d", any(), null) } returns page(Market.KR, days + LocalDate.of(2026, 11, 19))
        every { t.candles(Symbol("SPY"), "1d", any(), null) } returns page(Market.US, days)
        val source = TossIndexCloses(t, clock)

        val kr = source.closes(Market.KR, LocalDate.of(2026, 11, 19), 5)
        assertEquals((14..18).map { LocalDate.of(2026, 11, it) }, kr.map { it.date }, "the bar of the given day is not read")
        assertEquals(BigDecimal(18), kr.last().close)
        val us = source.closes(Market.US, LocalDate.of(2026, 11, 19), 3)
        assertEquals((16..18).map { LocalDate.of(2026, 11, it) }, us.map { it.date })
        verify { t.indicatorCandles("KOSPI", "1d", match { it >= 5 }, null) }
    }

    @Test
    fun withoutTossKeysThereAreNoClosesAndNothingIsCalled() {
        val t = toss(enabled = false)
        assertTrue(TossIndexCloses(t, clock).closes(Market.KR, LocalDate.of(2026, 11, 19), 60).isEmpty())
        assertTrue(TossIndexCloses(null, clock).closes(Market.US, LocalDate.of(2026, 11, 19), 60).isEmpty())
        verify(exactly = 0) { t.indicatorCandles(any(), any(), any(), any()) }
    }

    @Test
    fun aCompleteAnswerIsKeptForAnHourButAnAnswerWithoutTheLastCompletedDayIsAskedAgain() {
        val t = toss()
        every { t.indicatorCandles("KOSPI", "1d", any(), null) } returns page(Market.KR, days.dropLast(1))
        val source = TossIndexCloses(t, clock)
        val before = LocalDate.of(2026, 11, 19)

        source.closes(Market.KR, before, 5)
        source.closes(Market.KR, before, 5)
        verify(exactly = 2) { t.indicatorCandles("KOSPI", "1d", any(), null) }

        every { t.indicatorCandles("KOSPI", "1d", any(), null) } returns page(Market.KR, days)
        source.closes(Market.KR, before, 5)
        source.closes(Market.KR, before, 5)
        verify(exactly = 3) { t.indicatorCandles("KOSPI", "1d", any(), null) }

        clock.now = clock.now.plus(Duration.ofMinutes(61))
        source.closes(Market.KR, before, 5)
        verify(exactly = 4) { t.indicatorCandles("KOSPI", "1d", any(), null) }
    }

    @Test
    fun aFailedFetchIsThrownSoTheCycleRecordsItAndTheGateCloses() {
        val t = toss()
        every { t.candles(Symbol("SPY"), "1d", any(), null) } throws IllegalStateException("down")
        assertFailsWith<IllegalStateException> { TossIndexCloses(t, clock).closes(Market.US, LocalDate.of(2026, 11, 19), 60) }
    }
}
