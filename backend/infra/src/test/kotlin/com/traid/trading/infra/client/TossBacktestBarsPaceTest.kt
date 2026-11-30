package com.traid.trading.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.toss.TossCandle
import com.traid.support.toss.TossCandlePage
import com.traid.trading.command.application.BacktestRecord
import com.traid.trading.command.application.BacktestResultStore
import com.traid.trading.command.application.BacktestRunner
import com.traid.trading.command.application.StoredJudgmentHistory
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import com.traid.trading.infra.adapter.RequestPacer
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 백테스트의 일봉 요청이 공유 문 위에 얹은 자기 속도를 지킨다. 시계와 잠자기는 가짜라서 실제로 자지 않는다. 토스를 부르지 않는다. */
class TossBacktestBarsPaceTest {
    /** 가짜 시계: 잠자면 시계가 그만큼 간다. */
    private class FakeTime {
        var nanos = 0L
        val sleeps = mutableListOf<Long>()

        fun pacer(interval: Duration) =
            RequestPacer(interval, { nanos }, {
                sleeps += it
                nanos += it
            })
    }

    private fun page(
        from: LocalDate,
        to: LocalDate,
    ): TossCandlePage {
        val days =
            generateSequence(to) { it.minusDays(1) }
                .takeWhile { !it.isBefore(from) }
                .filter { it.dayOfWeek.value in 1..5 }
                .toList()
        val candles =
            days.mapIndexed { i, d ->
                val p = BigDecimal(100 + (days.size - i) / 5)
                TossCandle(d.atTime(0, 0).atOffset(ZoneOffset.ofHours(9)), p, p, p, p, BigDecimal(1000), "KRW")
            }
        return TossCandlePage(candles, null)
    }

    @Test
    fun thePacerSpacesRequestsByTheMinimumIntervalAndNeverSleepsForReal() {
        val time = FakeTime()
        val pacer = time.pacer(Duration.ofMillis(250))
        val at = mutableListOf<Long>()
        repeat(10) {
            pacer.acquire()
            at += time.nanos
        }
        assertEquals(List(9) { 250_000_000L }, at.zipWithNext { a, b -> b - a })
        // 요청 사이에 이미 간격이 지났으면 자지 않는다.
        time.nanos += 5_000_000_000L
        val before = time.sleeps.size
        pacer.acquire()
        assertEquals(before, time.sleeps.size)
        assertFailsWith<IllegalArgumentException> { RequestPacer.perSecond(0.0) }
    }

    @Test
    fun twoHundredSymbolsAreRequestedNoFasterThanTheBacktestPace() {
        val time = FakeTime()
        val requestAt = mutableListOf<Long>()
        val bars =
            TossBacktestBars(time.pacer(Duration.ofMillis(250)), { true }) { _, _ ->
                requestAt += time.nanos
                page(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 11, 13))
            }
        repeat(200) { bars.bars(Symbol("%06d".format(it)), Market.KR, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 11, 13)) }
        assertEquals(200, requestAt.size)
        assertTrue(requestAt.zipWithNext { a, b -> b - a }.all { it >= 250_000_000L }, "at most 4 requests per second")
        // 200건 / (초당 4건) = 약 50초(첫 요청은 기다리지 않는다).
        assertEquals(199 * 250_000_000L, requestAt.last() - requestAt.first())
    }

    @Test
    fun thePaceMustBeGreaterThanZeroAndBelowFive() {
        for (bad in listOf(0.0, -1.0, 5.0, 6.0, 1000.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertFailsWith<IllegalArgumentException>("$bad") { RequestPacer.perSecond(bad) }
        }
        RequestPacer.perSecond(4.9)
        RequestPacer.perSecond(0.5)
    }

    @Test
    fun aRateLimitWaitsItOutAndContinuesWithoutRealSleepingAndStaysPaced() {
        val time = FakeTime()
        val waits = mutableListOf<Duration>()
        var calls = 0
        val bars =
            TossBacktestBars(time.pacer(Duration.ofMillis(250)), { true }, {
                waits += it
                time.nanos += it.toNanos()
            }) { _, _ ->
                calls++
                when (calls) {
                    1, 2 -> throw IllegalStateException("토스 요청 실패: /api/v1/candles HttpClientErrorException\$TooManyRequests status=429")
                    3 ->
                        throw com.traid.support.toss
                            .TossRateLimitedException("토스 호출 한도 초과로 쉬는 중: candles")
                    else -> page(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 11, 13))
                }
            }
        val out = bars.bars(Symbol("005930"), Market.KR, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 11, 13))
        assertTrue(out.isNotEmpty())
        assertEquals(4, calls)
        assertEquals(listOf(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4)), waits)
        // 다른 오류는 기다리지 않고 그대로 실패한다.
        val broken = TossBacktestBars(time.pacer(Duration.ofMillis(250)), { true }, { waits += it }) { _, _ -> error("status=500") }
        assertFailsWith<IllegalStateException> {
            broken.bars(
                Symbol("005930"),
                Market.KR,
                LocalDate.of(2026, 5, 1),
                LocalDate.of(2026, 11, 13),
            )
        }
        assertEquals(3, waits.size)
        // 계속 429면 상한 뒤에 포기한다(제한 시간이 먼저 끊는 것이 보통이다).
        val always = TossBacktestBars(time.pacer(Duration.ZERO), { true }, { }) { _, _ -> error("status=429") }
        assertFailsWith<IllegalStateException> {
            always.bars(
                Symbol("005930"),
                Market.KR,
                LocalDate.of(2026, 5, 1),
                LocalDate.of(2026, 11, 13),
            )
        }
    }

    @Test
    fun aBacktestOverOneHundredMembersPerMarketRespectsThePace() {
        val time = FakeTime()
        val requestAt = mutableListOf<Long>()
        val asked = mutableListOf<Symbol>()
        val bars =
            TossBacktestBars(time.pacer(Duration.ofMillis(250)), { true }) { symbol, _ ->
                requestAt += time.nanos
                asked += symbol
                page(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 13))
            }
        val refreshed = Instant.parse("2026-11-18T00:00:00Z")
        val kr =
            IndexMemberSet(
                "KOSPI200",
                Market.KR,
                refreshed,
                null,
                (1..130).map { IndexMember("KOSPI200", Market.KR, Symbol("%06d".format(it)), "k$it", it.toDouble()) },
            )
        val us =
            IndexMemberSet(
                "SP500",
                Market.US,
                refreshed,
                null,
                (1..130).map { IndexMember("SP500", Market.US, Symbol("US%03d".format(it)), "u$it", it.toDouble()) },
            )
        val store =
            object : BacktestResultStore {
                override fun save(record: BacktestRecord) {}

                override fun latest(): BacktestRecord? = null
            }
        val history =
            object : StoredJudgmentHistory {
                override fun judgments(
                    from: Instant,
                    to: Instant,
                ): List<JudgmentInput> = emptyList()

                override fun nasdaqReadings(
                    from: Instant,
                    to: Instant,
                ): List<IndicatorReading> = emptyList()
            }
        val runner =
            BacktestRunner(
                RuleSet(
                    version = "bt",
                    primaryModel = "jev",
                    scope = TradingScope.INDEX_MEMBERS,
                    selection = SelectionOptions(backtestMembers = 200),
                ),
                TradingLimits(),
                { emptyList() },
                bars,
                history,
                store,
                { BigDecimal("1400") },
                Clock.fixed(Instant.parse("2026-11-20T01:00:00Z"), ZoneId.of("UTC")),
                { IndexMembership(listOf(kr, us)) },
            )
        runner.run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 13), priceOnly = true)

        assertEquals(200, asked.toSet().size)
        assertEquals(100, asked.count { it.value.startsWith("US") })
        assertTrue(requestAt.zipWithNext { a, b -> b - a }.all { it >= 250_000_000L }, "never faster than 4 requests per second")
        // 응용 쪽은 요청을 늘리지 않는다: 종목마다 한 번이다(일봉이 한 쪽에 다 들어온다).
        assertEquals(200, requestAt.size)
        assertTrue(Duration.ofNanos(requestAt.last() - requestAt.first()) >= Duration.ofSeconds(49))
    }
}
