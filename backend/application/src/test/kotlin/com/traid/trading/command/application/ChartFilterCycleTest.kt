package com.traid.trading.command.application

import com.traid.trading.command.domain.vo.ChartFilterRule
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.OrderKind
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

/** 판정 경로의 차트 거름망(ADR-0024 1절)을 엔진 순환 전체로 시험한다(메모리 시험대, 실제 주문 없음). */
class ChartFilterCycleTest {
    private val wed = LocalDate.of(2026, 11, 18)
    private val plain = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.WATCHLIST)
    private val filtered = plain.copy(entry = EntryRule(chartFilter = ChartFilterRule(enabled = true)))

    /** 100원 근처(ATR 2)의 40봉. 110원 근처에 두 번 닿은 저항선(110.15)이 있다. */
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
        // 저항선 바로 아래(109)다. 거름망이 꺼져 있으면(절이 없는 규칙 파일의 코드 기본값) 옛 동작대로 산다.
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
        // 날짜가 바뀌면 다시 받는다. 전일(목요일) 일봉이 나와 있으면 그날은 한 번만 받는다.
        rig.clock.now = rig.clock.now.plus(Duration.ofDays(1))
        rig.quotes.candles[SAMSUNG] = resistanceAt110 + resistanceAt110.last().copy(date = wed.plusDays(1))
        repeat(2) { rig.cycle.run() }
        assertEquals(listOf(SAMSUNG, SAMSUNG), rig.quotes.candleCalls)
    }

    @Test
    fun candlesThatStopBeforeThePreviousTradingDayAreNotRemembered() {
        // 금요일인데 공급자가 목요일 일봉을 아직 내지 않았다(마지막 봉이 수요일). 하루 묵은 목록을 그날 내내 쓰지 않도록 순환마다 다시 받는다.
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
        // 실패는 기억하지 않는다: 다음 순환이 다시 받아서 산다.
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
            it.cycle.run() // 체결과 보호 주문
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
        // 청산과 보호 주문은 그대로다: 고정 청산, 진입가 -5% 보호 주문.
        val position = assertNotNull(rig.store.positions.find(SAMSUNG))
        val oldPosition = assertNotNull(before.store.positions.find(SAMSUNG))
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
