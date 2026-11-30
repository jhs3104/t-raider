package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BacktesterTest {
    private val a = SAMSUNG
    private val b = Symbol("000660")

    // 진입일 D = 2026-11-17(화). 그 앞 20거래일 + 뒤 3거래일.
    private val d = LocalDate.of(2026, 11, 17)
    private val rules = RuleSet(version = "bt-1", primaryModel = "jev", staleness = Duration.ofHours(12), scope = TradingScope.WATCHLIST)

    private fun weekdaysBefore(
        end: LocalDate,
        n: Int,
    ): List<LocalDate> =
        generateSequence(end.minusDays(1)) {
            it.minusDays(1)
        }.filter { it.dayOfWeek.value in 1..5 }.take(n).toList().reversed()

    private fun at(
        date: LocalDate,
        time: String,
    ): Instant = date.atTime(LocalTime.parse(time)).atZone(ZoneId.of("Asia/Seoul")).toInstant()

    private val history = weekdaysBefore(d, 20)
    private val d1 = LocalDate.of(2026, 11, 18)
    private val d2 = LocalDate.of(2026, 11, 19)
    private val d3 = LocalDate.of(2026, 11, 20)

    private fun hist(sym: Symbol): BacktestSeries {
        val bars = history.mapIndexed { i, date -> DailyBar(date, bd("100"), if (i == 19) bd("105") else bd("100")) }
        return BacktestSeries(sym, Market.KR, bars)
    }

    /** A: 익절 시나리오. D 종가 107에 진입 주문, D+1 시가 체결, D+2 종가 118에서 익절, D+3 시가 118 체결. */
    private fun seriesA() =
        hist(a).let {
            it.copy(
                bars =
                    it.bars +
                        listOf(
                            DailyBar(d, bd("106"), bd("107")),
                            DailyBar(d1, bd("107"), bd("104")),
                            DailyBar(d2, bd("110"), bd("118")),
                            DailyBar(d3, bd("118"), bd("118")),
                        ),
            )
        }

    /** B: 같은 진입, D+2 시가 90으로 갭하락해 보호 주문이 발동. */
    private fun seriesB() =
        hist(b).let {
            it.copy(
                bars =
                    it.bars +
                        listOf(
                            DailyBar(d, bd("106"), bd("107")),
                            DailyBar(d1, bd("107"), bd("104")),
                            DailyBar(d2, bd("90"), bd("90")),
                            DailyBar(d3, bd("90"), bd("90")),
                        ),
            )
        }

    private fun judgment(
        sym: Symbol,
        id: String,
        decidedAt: Instant,
    ) = JudgmentInput(id, sym, Market.KR, JudgmentDirection.POSITIVE, bd("0.9"), "jev", decidedAt, false, false, false, true)

    private fun input(
        series: List<BacktestSeries>,
        judgments: List<JudgmentInput>,
        watch: Set<Symbol> = series.map { it.symbol }.toSet(),
    ) = BacktestInput(rules, TradingLimits(), series, judgments, emptyList(), watch)

    @Test
    fun runsTheSameRulesAndComputesNetPnlAfterCosts() {
        val r = Backtester().run(input(listOf(seriesA()), listOf(judgment(a, "j1", at(d, "10:00")))))
        assertEquals(1, r.tradeCount)
        val t = r.trades.single()
        assertEquals(2803, t.quantity) // 300000 / 107 내림
        assertEquals(0, bd("107").compareTo(t.entryPrice))
        assertEquals(0, bd("118").compareTo(t.exitPrice))
        assertEquals("exit.take_profit", t.exitRuleId)
        assertEquals("entry.judgment_sma", t.entryRuleId)
        // (118-107) x 2803 = 30833, 비용: 매수 449.8815 + 매도 496.131
        assertEquals(0, bd("29886.9875").compareTo(t.netPnlKrw))
        assertEquals(0, bd("29886.9875").compareTo(r.netPnlKrw))
        assertEquals(bd("1.0000"), r.winRate)
        assertTrue(r.optimistic)
        assertTrue(r.openPositions.isEmpty())
    }

    @Test
    fun maxDrawdownIsPeakToTroughOfEquityCurve() {
        val r = Backtester().run(input(listOf(seriesA()), listOf(judgment(a, "j1", at(d, "10:00")))))
        // D+1 종가 104: (104-107) x 2803 = -8409
        assertEquals(0, bd("8409").compareTo(r.maxDrawdownKrw))
    }

    @Test
    fun perRuleBreakdownAndWinRate() {
        val judgments = listOf(judgment(a, "ja", at(d, "10:00")), judgment(b, "jb", at(d, "10:00")))
        val r = Backtester().run(input(listOf(seriesA(), seriesB()), judgments))
        assertEquals(2, r.tradeCount)
        assertEquals(bd("0.5000"), r.winRate)
        assertEquals(listOf("exit.take_profit", "protective.stop_loss"), r.byExitRule.map { it.ruleId })
        assertEquals(listOf(1, 1), r.byExitRule.map { it.trades })
        assertEquals(listOf(1, 0), r.byExitRule.map { it.wins })
        assertEquals(listOf("entry.judgment_sma"), r.byEntryRule.map { it.ruleId })
        assertEquals(2, r.byEntryRule.single().trades)
        val stopTrade = r.trades.single { it.symbol == b }
        assertEquals(0, bd("90").compareTo(stopTrade.exitPrice))
        assertTrue(stopTrade.netPnlKrw.signum() < 0)
        assertEquals(r.trades.fold(java.math.BigDecimal.ZERO) { x, t -> x.add(t.netPnlKrw) }, r.netPnlKrw)
    }

    @Test
    fun sameInputGivesIdenticalResult() {
        val judgments = listOf(judgment(a, "ja", at(d, "10:00")), judgment(b, "jb", at(d, "10:00")))
        val first = Backtester().run(input(listOf(seriesA(), seriesB()), judgments))
        val second = Backtester().run(input(listOf(seriesA(), seriesB()), judgments))
        assertEquals(first, second)
        assertNotEquals(0, first.equityCurve.size)
    }

    @Test
    fun judgmentAfterTheBarIsNotUsedThatDay() {
        // D 종가 직전 틱은 15:29. 15:45에 끝난 판정은 D의 어느 틱에도 쓸 수 없고, 다음날엔 이미 낡았다.
        val late = judgment(a, "j-late", at(d, "15:45"))
        val r = Backtester().run(input(listOf(seriesA()), listOf(late)))
        assertEquals(0, r.ordersSubmitted)
        assertEquals(0, r.tradeCount)
    }

    @Test
    fun noTradeEverEntersBeforeItsJudgmentExisted() {
        val fresh = judgment(a, "j1", at(d1, "10:00")) // D+1 오전에 나온 판정
        val r = Backtester().run(input(listOf(seriesA()), listOf(fresh)))
        assertTrue(r.trades.isEmpty() || r.trades.all { it.entryAt.isAfter(fresh.decidedAt) })
        // D+1 종가 틱(15:29)에 처음 쓸 수 있으므로 진입 체결은 D+2 시가 이후다.
        assertTrue(r.openPositions.all { it.openedAt.isAfter(fresh.decidedAt) })
        assertTrue(r.ordersSubmitted > 0)
    }

    @Test
    fun judgmentsDoNotLeakAcrossSymbolsNotInWatchlist() {
        val r = Backtester().run(input(listOf(seriesA(), seriesB()), listOf(judgment(b, "jb", at(d, "10:00"))), watch = setOf(a)))
        assertEquals(0, r.ordersSubmitted)
    }

    @Test
    fun withoutJudgmentsNothingTrades() {
        val r = Backtester().run(input(listOf(seriesA()), emptyList()))
        assertEquals(0, r.ordersSubmitted)
        assertEquals(null, r.winRate)
        assertEquals(0, bd("0").compareTo(r.maxDrawdownKrw))
    }

    @Test
    fun limitRefusalsAreCounted() {
        val tight = TradingLimits(maxOrdersPerDay = 1)
        // 같은 날 두 종목 진입: 하나는 주문 수 한도에 막힌다.
        val judgments = listOf(judgment(a, "ja", at(d, "10:00")), judgment(b, "jb", at(d, "10:00")))
        val r = Backtester().run(input(listOf(seriesA(), seriesB()), judgments).copy(limits = tight))
        assertEquals(1, r.refusals["ORDER_COUNT"])
    }

    @Test
    fun priceOnlyVariantEntersWithoutAnyJudgment() {
        val r = Backtester().run(input(listOf(seriesA()), emptyList()).copy(rules = rules.copy(priceOnly = true)))
        assertTrue(r.tradeCount >= 1, "price-only entries need no judgment")
        assertTrue(r.trades.all { it.entryRuleId == "entry.judgment_sma" })
    }
}
