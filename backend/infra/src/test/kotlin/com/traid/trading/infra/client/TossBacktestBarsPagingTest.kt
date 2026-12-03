package com.traid.trading.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.toss.TossCandle
import com.traid.support.toss.TossCandlePage
import com.traid.trading.infra.adapter.RequestPacer
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 두 측정(ADR-0033)은 2년 + 웜업을 받는다. 토스 일봉은 한 번 200개이고 `before`로 이어 받는다. 가짜 공급자의 이어 받기 값은 이 테스트의 가정이다. */
class TossBacktestBarsPagingTest {
    private val today = LocalDate.of(2026, 11, 20)
    private val clock = Clock.fixed(Instant.parse("2026-11-21T00:00:00Z"), ZoneOffset.UTC)

    private fun history(weekdays: Int): List<TossCandle> =
        generateSequence(today) { it.minusDays(1) }
            .filter { it.dayOfWeek.value in 1..5 }
            .take(weekdays)
            .map { d ->
                val p = BigDecimal(100)
                TossCandle(d.atTime(0, 0).atOffset(ZoneOffset.ofHours(9)), p, p, p, p, BigDecimal(1000), "KRW")
            }.toList()

    private val fiveYears = history(5 * 261)

    /** `before` 전의 봉을 최신부터 [TossBacktestBars.PAGE]개 준다. 마지막 페이지면 이어 받을 자리가 없다. */
    private fun bars(
        asked: MutableList<OffsetDateTime?>,
        listed: List<TossCandle> = fiveYears,
    ) = TossBacktestBars(RequestPacer(Duration.ZERO, { 0L }, {}), { true }, clock = clock) { _, before ->
        asked += before
        val older = listed.filter { before == null || it.timestamp.isBefore(before) }
        val page = older.take(TossBacktestBars.PAGE)
        TossCandlePage(page, if (older.size > TossBacktestBars.PAGE) page.last().timestamp else null)
    }

    private fun expected(
        from: LocalDate,
        to: LocalDate,
        listed: List<TossCandle> = fiveYears,
    ) = listed.map { it.timestamp.toLocalDate() }.filter { !it.isBefore(from) && !it.isAfter(to) }.sorted()

    @Test
    fun twoYearsWithWarmupComeBackWholeWithinTheCap() {
        val asked = mutableListOf<OffsetDateTime?>()
        val from = today.minusYears(2).minusDays(150)
        val out = bars(asked).bars(Symbol("005930"), Market.KR, from, today)
        assertEquals(expected(from, today), out.map { it.date })
        assertTrue(asked.size <= TossBacktestBars.MAX_PAGES)
        assertEquals(today.plusDays(1).atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toOffsetDateTime(), asked.first())
    }

    @Test
    fun aPastRangeStartsFromTheDayAfterItsEndInsteadOfToday() {
        val asked = mutableListOf<OffsetDateTime?>()
        val to = today.minusYears(2)
        val from = to.minusYears(2).minusDays(150)
        val out = bars(asked).bars(Symbol("005930"), Market.KR, from, to)
        assertEquals(expected(from, to), out.map { it.date }, "nothing missing at either end")
        assertEquals(to.plusDays(1).atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toOffsetDateTime(), asked.first())
        assertTrue(asked.size <= TossBacktestBars.MAX_PAGES)
    }

    @Test
    fun aRangeUpToTodayStartsFromTheNewestBar() {
        val asked = mutableListOf<OffsetDateTime?>()
        val sameDay = Clock.fixed(Instant.parse("2026-11-20T03:00:00Z"), ZoneOffset.UTC)
        TossBacktestBars(RequestPacer(Duration.ZERO, { 0L }, {}), { true }, clock = sameDay) { _, before ->
            asked += before
            TossCandlePage(fiveYears.take(10), null)
        }.bars(Symbol("005930"), Market.KR, today.minusDays(5), today)
        assertNull(asked.single())
    }

    @Test
    fun runningOutOfRequestsBeforeTheStartFailsInsteadOfReturningAShorterHistory() {
        val asked = mutableListOf<OffsetDateTime?>()
        val e =
            assertFailsWith<IllegalStateException> {
                bars(asked).bars(Symbol("005930"), Market.KR, today.minusYears(5).plusDays(14), today)
            }
        assertEquals(TossBacktestBars.MAX_PAGES, asked.size)
        assertTrue("005930" in e.message!!)
    }

    @Test
    fun aLateListingEndsEarlyWithoutFailing() {
        val asked = mutableListOf<OffsetDateTime?>()
        val young = history(300)
        val from = today.minusYears(2).minusDays(150)
        val out = bars(asked, young).bars(Symbol("005930"), Market.KR, from, today)
        assertEquals(expected(from, today, young), out.map { it.date })
        assertEquals(300, out.size)
        assertEquals(2, asked.size)
    }
}
