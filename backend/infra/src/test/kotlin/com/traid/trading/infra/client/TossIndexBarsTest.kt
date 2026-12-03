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
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** 시장 추세 관문(ADR-0033)의 지수 일봉: 국내는 KOSPI 지표 일봉, 미국은 SPY 종목 일봉. 가짜 공급자만 쓴다. */
class TossIndexBarsTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-21T00:00:00Z"), ZoneOffset.UTC)
    private val pacer = RequestPacer(Duration.ZERO, { 0L }, {})
    private val day = LocalDate.of(2026, 11, 20)

    private fun page(close: Int): TossCandlePage {
        val p = BigDecimal(close)
        return TossCandlePage(listOf(TossCandle(day.atTime(0, 0).atOffset(ZoneOffset.ofHours(9)), p, p, p, p, BigDecimal.ZERO, null)), null)
    }

    @Test
    fun eachMarketReadsItsOwnIndexSeries() {
        val asked = mutableListOf<String>()
        val bars =
            TossIndexBars(
                TossBacktestBars(pacer, { true }, clock = clock) { s, _ ->
                    asked += "kr:${s.value}"
                    page(2_500)
                },
                TossBacktestBars(pacer, { true }, clock = clock) { s, _ ->
                    asked += "us:${s.value}"
                    page(600)
                },
            )
        assertEquals(BigDecimal(2_500), bars.bars(Market.KR, day.minusDays(5), day).single().close)
        assertEquals(BigDecimal(600), bars.bars(Market.US, day.minusDays(5), day).single().close)
        assertEquals(listOf("kr:KOSPI", "us:SPY"), asked)
        assertEquals("KOSPI", TossIndexBars.KR_INDEX)
        assertEquals(Symbol("SPY"), Symbol(TossIndexBars.US_INDEX))
    }

    @Test
    fun withoutTossKeysThereAreNoIndexBars() {
        val bars = TossIndexBars(null, pacer, clock)
        assertFailsWith<IllegalStateException> { bars.bars(Market.KR, day.minusDays(5), day) }
        assertFailsWith<IllegalStateException> { bars.bars(Market.US, day.minusDays(5), day) }
    }
}
