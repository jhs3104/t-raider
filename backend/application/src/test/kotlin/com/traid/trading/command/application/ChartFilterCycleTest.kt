package com.traid.trading.command.application

import com.traid.trading.command.domain.vo.ChartFilterRule
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChartFilterCycleTest {
    private val wed = LocalDate.of(2026, 11, 18)
    private val plain = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.WATCHLIST)
    private val filtered = plain.copy(entry = EntryRule(chartFilter = ChartFilterRule(enabled = true)))

    private val resistanceAt110: List<DailyCandle> =
        (0 until 40).map { i ->
            val high = mapOf(10 to 110.0, 20 to 110.3)[i] ?: 101.0
            DailyCandle(
                wed.minusDays((39 - i).toLong()),
                BigDecimal("100"),
                BigDecimal.valueOf(high),
                BigDecimal("99"),
                BigDecimal("100"),
                BigDecimal("1000"),
            )
        }

    private fun rig(rules: RuleSet) = Rig(rules = rules).also { it.quotes.candles[SAMSUNG] = resistanceAt110 }

    private val Rig.entries get() = store.orders.all().filter { it.kind == OrderKind.ENTRY }

    @Test
    fun withoutTheSectionTheCycleOrdersExactlyAsBeforeAndFetchesNoCandles() {
        val before = rig(plain)
        val explicitOff = rig(plain.copy(entry = EntryRule(chartFilter = ChartFilterRule(enabled = false, minRoomAtr = BigDecimal("5")))))
        listOf(before, explicitOff).forEach {
            it.price("109")
            it.judge()
            it.cycle.run()
        }
        val a = before.entries.single()
        val b = explicitOff.entries.single()
        assertEquals("entry.judgment_sma", a.ruleId)
        assertEquals(a.quantity, b.quantity)
        assertEquals(a.limitPrice, b.limitPrice)
        assertEquals(a.inputSnapshot.values, b.inputSnapshot.values)
        assertTrue(
            a.inputSnapshot.values.keys
                .none { it.startsWith("chart") },
        )
        assertTrue(before.quotes.candleCalls.isEmpty(), "a switched-off filter fetches no candles")
        assertTrue(explicitOff.quotes.candleCalls.isEmpty())
    }

    @Test
    fun aCandidateUnderAResistanceIsNotBoughtAndTheReasonIsCounted() {
        val rig = rig(filtered)
        rig.price("109")
        rig.judge()
        val report = rig.cycle.run()
        assertTrue(rig.entries.isEmpty())
        assertEquals(1, assertNotNull(report.selection).rejections["no_room_to_resistance"])
        val path = report.selection.paths.first { it.id == "entry.judgment_sma" }
        assertEquals(1, path.rejections["no_room_to_resistance"])
        assertEquals(0, path.entered)
    }

    @Test
    fun completedCandlesAreFetchedOncePerTradingDate() {
        val rig = rig(filtered)
        rig.price("109")
        rig.judge()
        repeat(3) { rig.cycle.run() }
        assertEquals(listOf(SAMSUNG), rig.quotes.candleCalls, "the same day's completed candles are not fetched again")
        rig.clock.now = rig.clock.now.plus(Duration.ofDays(1))
        rig.quotes.candles[SAMSUNG] = resistanceAt110 + resistanceAt110.last().copy(date = wed.plusDays(1))
        repeat(2) { rig.cycle.run() }
        assertEquals(listOf(SAMSUNG, SAMSUNG), rig.quotes.candleCalls)
    }

    @Test
    fun candlesThatStopBeforeThePreviousTradingDayAreNotRemembered() {
        val rig = rig(filtered)
        rig.clock.now = rig.clock.now.plus(Duration.ofDays(1))
        rig.price("109")
        rig.judge()
        repeat(3) { rig.cycle.run() }
        assertEquals(listOf(SAMSUNG, SAMSUNG, SAMSUNG), rig.quotes.candleCalls)
    }

    @Test
    fun whenTheCandlesCannotBeReadTheCandidateIsNotBoughtAndTheNextCycleTriesAgain() {
        val rig = rig(filtered)
        rig.price("106")
        rig.judge()
        rig.quotes.candlesFail = true
        val failed = rig.cycle.run()
        assertTrue(rig.entries.isEmpty())
        assertEquals(1, failed.selection!!.rejections["chart_unavailable"])
        assertTrue(failed.failures.any { it.startsWith("candles 005930") })
        rig.quotes.candlesFail = false
        rig.cycle.run()
        assertEquals(1, rig.entries.size)
    }

    @Test
    fun aPassingCandidateIsBoughtWithFixedExitsAndTheOrderRecordsWhatTheFilterSaw() {
        val rig = rig(filtered)
        val before = rig(plain)
        listOf(rig, before).forEach {
            it.price("106")
            it.judge()
            it.cycle.run()
            it.cycle.run()
        }
        val entry = rig.entries.single()
        val old = before.entries.single()
        assertEquals(old.quantity, entry.quantity)
        assertEquals(old.limitPrice, entry.limitPrice)
        val v = entry.inputSnapshot.values
        assertEquals("110.1500", v["chartResistance"])
        assertEquals("2.0000", v["chartAtr"])
        assertEquals("2.0750", v["chartRoomAtr"])
        assertEquals("false", v["chartFallingTrendline"])
        assertEquals(old.inputSnapshot.values, v.filterKeys { !it.startsWith("chart") })
        val position = assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        val oldPosition = assertNotNull(before.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertEquals(ExitPolicy.FIXED, position.exitPolicy)
        assertNull(position.stopPrice)
        assertEquals(oldPosition.maxHoldingTradingDays, position.maxHoldingTradingDays)
        val protective =
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.PROTECTIVE }
        val oldProtective =
            before.store.orders
                .all()
                .single { it.kind == OrderKind.PROTECTIVE }
        assertEquals(oldProtective.limitPrice, protective.limitPrice)
        assertEquals(oldProtective.ruleId, protective.ruleId)
    }
}
