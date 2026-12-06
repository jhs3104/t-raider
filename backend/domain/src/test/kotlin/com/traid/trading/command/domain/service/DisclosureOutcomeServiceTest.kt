package com.traid.trading.command.domain.service

import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DisclosureExit
import com.traid.trading.command.domain.vo.DisclosureOutcome
import com.traid.trading.command.domain.vo.DisclosureSignal
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import com.traid.trading.command.domain.vo.PricePoint
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class DisclosureOutcomeServiceTest {
    private val cost = BigDecimal("0.3")
    private val friday = LocalDate.of(2025, 3, 7)
    private val monday = LocalDate.of(2025, 3, 10)

    private fun bd(v: Int) = BigDecimal(v)

    private fun signal(
        on: LocalDate = friday,
        no: String = "r-$on",
        kind: DisclosureSignalKind = DisclosureSignalKind.SUPPLY_CONTRACT,
    ) = DisclosureSignal(no, kind, Symbol("005930"), on)

    /** [first]부터 평일마다 한 봉. 고가·저가는 [lows]가 주지 않으면 시가·종가 사이다. */
    private fun bars(
        first: LocalDate,
        vararg openClose: Pair<Int, Int>,
        lows: Map<Int, Int> = emptyMap(),
    ): List<DailyCandle> {
        var day = first
        return openClose.mapIndexed { i, (open, close) ->
            if (i > 0) day = day.plusDays(1)
            while (day.dayOfWeek.value > 5) day = day.plusDays(1)
            val low = lows[i]?.let(::bd) ?: bd(minOf(open, close))
            DailyCandle(day, bd(open), bd(maxOf(open, close)), low, bd(close), bd(1000))
        }
    }

    /** 시장의 거래일이 그 종목의 봉 날짜와 같은 경우. */
    private fun follow(
        signal: DisclosureSignal,
        candles: List<DailyCandle>,
        marketDays: List<LocalDate> = candles.map { it.date },
    ) = DisclosureOutcomeService.follow(signal, candles, marketDays, cost)

    private fun followInTurn(
        signals: List<DisclosureSignal>,
        candles: List<DailyCandle>,
    ) = DisclosureOutcomeService.followInTurn(signals, candles, candles.map { it.date }, cost)

    @Test
    fun entryIsTheOpenOfTheFirstTradingDayAfterTheReceiptDateNeverTheReceiptDayBar() {
        // 접수일(금) 봉의 시가는 100, 다음 거래일(월) 시가는 120이다. 접수일 봉을 쓰면 진입가가 100이 되어 실패한다.
        val candles = bars(friday, 100 to 130, 120 to 121, 121 to 122)
        val out = assertIs<DisclosureOutcome.Closed>(follow(signal(), candles + flat(candles.last().date, 25)))
        assertEquals(monday, out.entryDate)
        assertEquals(bd(120), out.entryPrice)
        assertEquals(0, BigDecimal("114").compareTo(out.stopPrice), "-5% of the entry open")
    }

    @Test
    fun aReceiptOnAWeekendBuysOnTheNextTradingDay() {
        val candles = bars(friday, 100 to 100, 110 to 110) + flat(monday, 25)
        val out = assertIs<DisclosureOutcome.Closed>(follow(signal(LocalDate.of(2025, 3, 8)), candles))
        assertEquals(monday, out.entryDate)
        assertEquals(bd(110), out.entryPrice)
    }

    @Test
    fun theNextTradingDayIsTheMarketsAndASymbolWithoutABarThatDayIsNotBought() {
        // 시장은 월요일에 열렸는데 이 종목은 월요일 봉이 없다(거래 정지 등). 화요일 봉으로 사지 않는다.
        val candles = bars(friday, 100 to 100) + flat(monday, 25)
        val market = listOf(friday, monday) + candles.drop(1).map { it.date }
        assertEquals(DisclosureOutcome.EntryMissing, follow(signal(), candles, market))
    }

    @Test
    fun aDisclosureThatWasNotBoughtDoesNotBlockTheNextOne() {
        val candles = bars(friday, 100 to 100) + flat(monday, 30)
        val market = listOf(friday, monday) + candles.drop(1).map { it.date }
        val later = signal(candles[3].date)
        val out = DisclosureOutcomeService.followInTurn(listOf(signal(), later), candles, market, cost)
        assertEquals(DisclosureOutcome.EntryMissing, out[0].second)
        assertEquals(candles[4].date, assertIs<DisclosureOutcome.Closed>(out[1].second).entryDate)
    }

    /** [after] 다음 평일부터 [n]봉, 시가·종가 모두 110. */
    private fun flat(
        after: LocalDate,
        n: Int,
    ): List<DailyCandle> = bars(after.plusDays(1), *Array(n) { 110 to 110 })

    @Test
    fun theStopFiresOnlyOnOpensAndClosesNotOnTheIntradayLow() {
        // 진입 100, 손절 95. 다음 날 저가 90은 보지 않는다. 그다음 날 시가 94에서 판다.
        val candles = bars(friday, 50 to 50, 100 to 99, 99 to 98, 94 to 97, lows = mapOf(2 to 90))
        val out = assertIs<DisclosureOutcome.Closed>(follow(signal(), candles))
        assertEquals(candles[3].date, out.exitDate)
        assertEquals(PricePoint.OPEN, out.exitPoint)
        assertEquals(bd(94), out.exitPrice)
        assertEquals(DisclosureExit.STOP_LOSS, out.exit)
        assertEquals(3, out.heldTradingDays, "the entry day is the first")
        assertEquals(0, BigDecimal("-6").compareTo(out.grossReturnPct))
        assertEquals(0, BigDecimal("-6.3").compareTo(out.netReturnPct))
    }

    @Test
    fun theEntryDayIsCheckedOnlyAtItsClose() {
        val candles = bars(friday, 50 to 50, 100 to 95, 120 to 120)
        val out = assertIs<DisclosureOutcome.Closed>(follow(signal(), candles))
        assertEquals(candles[1].date, out.exitDate)
        assertEquals(PricePoint.CLOSE, out.exitPoint)
        assertEquals(1, out.heldTradingDays)
        assertEquals(DisclosureExit.STOP_LOSS, out.exit)
    }

    @Test
    fun withoutAStopTheTradeEndsAtTheCloseOfTheTwentiethTradingDayCountingTheEntryDay() {
        assertEquals(20, DisclosureOutcomeService.MAX_HOLDING_TRADING_DAYS)
        assertEquals(0, BigDecimal("-5").compareTo(DisclosureOutcomeService.STOP_LOSS_PCT))
        val rising = (0..24).map { 100 + it to 101 + it }.toTypedArray()
        val candles = bars(friday, 50 to 50, *rising)
        val out = assertIs<DisclosureOutcome.Closed>(follow(signal(), candles))
        assertEquals(candles[20].date, out.exitDate, "entry bar candles[1] is day 1, candles[20] is day 20 (19 sessions after entry)")
        assertEquals(PricePoint.CLOSE, out.exitPoint)
        assertEquals(bd(120), out.exitPrice)
        assertEquals(DisclosureExit.MAX_HOLDING, out.exit)
        assertEquals(20, out.heldTradingDays)
        assertEquals(0, BigDecimal("20").compareTo(out.grossReturnPct))
        assertEquals(0, BigDecimal("19.7").compareTo(out.netReturnPct))
    }

    @Test
    fun aStopAtTheTwentiethCloseIsAStopNotTheHoldingLimit() {
        val path = (0..18).map { 100 to 100 } + listOf(100 to 90)
        val candles = bars(friday, 50 to 50, *path.toTypedArray())
        val out = assertIs<DisclosureOutcome.Closed>(follow(signal(), candles))
        assertEquals(20, out.heldTradingDays)
        assertEquals(DisclosureExit.STOP_LOSS, out.exit)
    }

    @Test
    fun tooFewBarsOrNoTradingDayAfterTheReceiptIsUnfinished() {
        val short = bars(friday, 50 to 50, *Array(19) { 100 to 100 })
        assertEquals(DisclosureOutcome.Unfinished, follow(signal(), short), "day 20 is missing")
        assertEquals(DisclosureOutcome.Unfinished, follow(signal(), bars(friday, 50 to 50)))
    }

    @Test
    fun disclosuresWhileAScoredTradeIsOpenAreOverlappingUntilItsExitDayInclusive() {
        // 첫 공시(금)는 월요일에 사서 진입일을 첫날로 20번째 거래일 종가에 판다.
        val candles = bars(friday, *Array(60) { 100 to 100 })
        val firstExit = candles[20].date
        val sameDay = signal(friday, no = "a2")
        val during = signal(candles[5].date)
        val onExit = signal(firstExit)
        val afterExit = signal(candles[21].date)
        val out = followInTurn(listOf(afterExit, onExit, during, sameDay, signal(friday, no = "a1")), candles)
        assertEquals(listOf("a1", "a2", during.rceptNo, onExit.rceptNo, afterExit.rceptNo), out.map { it.first.rceptNo })
        val first = assertIs<DisclosureOutcome.Closed>(out[0].second)
        assertEquals(firstExit, first.exitDate)
        assertEquals(DisclosureOutcome.Overlapping, out[1].second, "same symbol, same kind, same day")
        assertEquals(DisclosureOutcome.Overlapping, out[2].second)
        assertEquals(DisclosureOutcome.Overlapping, out[3].second, "received on the exit day")
        val next = assertIs<DisclosureOutcome.Closed>(out[4].second)
        assertEquals(candles[22].date, next.entryDate)
    }

    @Test
    fun anUnfinishedTradeKeepsBlockingToTheEnd() {
        val candles = bars(friday, *Array(10) { 100 to 100 })
        val out = followInTurn(listOf(signal(friday), signal(candles[5].date)), candles)
        assertEquals(listOf(DisclosureOutcome.Unfinished, DisclosureOutcome.Overlapping), out.map { it.second })
    }

    @Test
    fun oneSymbolAndOneKindAtATime() {
        val candles = bars(friday, 100 to 100)
        assertFailsWith<IllegalArgumentException> {
            followInTurn(
                listOf(signal(kind = DisclosureSignalKind.DILUTION), signal(kind = DisclosureSignalKind.SUPPLY_CONTRACT)),
                candles,
            )
        }
    }
}
