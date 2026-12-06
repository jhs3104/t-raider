package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.LevelExitRules
import com.traid.trading.command.domain.vo.LevelPlan
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingLimits
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LevelPlannerServiceTest {
    private val exits = LevelExitRules(riskBudgetKrw = BigDecimal("6000"))

    private fun bd(s: String) = BigDecimal(s)

    private fun plan(
        entry: String,
        atr: Double,
        levels: List<Double>,
        market: Market = Market.US,
    ) = LevelPlannerService.plan(exits, market, bd(entry), atr, levels)

    @Test
    fun `stop sits half an atr under the nearest support`() {
        val p = plan("100", 2.0, listOf(95.0, 90.0, 110.0))
        assertEquals(bd("94.00"), p.stop)
        assertEquals(bd("95.00"), p.supportUsed)
    }

    @Test
    fun `a support right under the entry is clamped to the minimum stop distance`() {
        assertEquals(bd("98.00"), plan("100", 1.0, listOf(99.5)).stop)
    }

    @Test
    fun `a far support is clamped to the maximum stop distance`() {
        assertEquals(bd("92.00"), plan("100", 1.0, listOf(80.0)).stop)
    }

    @Test
    fun `no support uses the fallback stop`() {
        assertEquals(bd("95.00"), plan("100", 2.0, listOf(120.0)).stop)
        assertNull(plan("100", 2.0, listOf(120.0)).supportUsed)
    }

    @Test
    fun `the stop is below the entry and rounds down to the market's price step`() {
        val kr = plan("70350", 900.0, listOf(66000.0), Market.KR)
        assertEquals(0, kr.stop.scale())
        assertTrue(kr.stop < bd("70350"))
        // 진입가 -2% ~ -8% 안.
        assertTrue(kr.stop <= bd("70350") * bd("0.98") && kr.stop >= (bd("70350") * bd("0.92")).subtract(BigDecimal.ONE))
    }

    // 목표와 손익비

    @Test
    fun `target is the next resistance above the entry or the fallback`() {
        assertEquals(bd("108.00"), plan("100", 2.0, listOf(95.0, 108.0, 120.0)).target)
        assertEquals(bd("110.00"), plan("100", 2.0, listOf(95.0)).target)
    }

    @Test
    fun `reward over risk uses the resistance and the stop`() {
        // 손절 94, 위험 6, 저항선 112 -> 보상 12 -> 2.0
        val p = plan("100", 2.0, listOf(95.0, 112.0))
        assertEquals(0, p.rewardRisk!!.compareTo(bd("2")))
        assertTrue(LevelPlannerService.hasRoom(p, BreakoutRule(enabled = true)))
    }

    @Test
    fun `a resistance too close fails the room filter and no resistance passes it`() {
        val tight = plan("100", 2.0, listOf(95.0, 103.0)) // 보상 3 / 위험 6 = 0.5
        assertFalse(LevelPlannerService.hasRoom(tight, BreakoutRule(enabled = true)))
        val none = plan("100", 2.0, listOf(95.0))
        assertNull(none.rewardRisk)
        assertTrue(LevelPlannerService.hasRoom(none, BreakoutRule(enabled = true)))
        // 기준을 낮추면 통과한다(경계값: 정확히 같으면 통과).
        assertTrue(LevelPlannerService.hasRoom(tight, BreakoutRule(enabled = true, minRewardRisk = bd("0.5"))))
    }

    // 수량

    private val limits = TradingLimits() // 종목당 500,000원

    @Test
    fun `quantity is the smaller of the symbol limit and the risk budget`() {
        // 진입 10,000 손절 9,500 -> 위험 500원 -> 6000/500 = 12, 한도로는 50주.
        val p = LevelPlan(bd("10000"), bd("9500"), bd("11000"), null, null, null)
        assertEquals(12, LevelPlannerService.quantity(exits, limits, p, BigDecimal.ONE))
        // 위험 예산이 넉넉하면 종목당 한도가 막는다.
        val rich = exits.copy(riskBudgetKrw = bd("100000"))
        assertEquals(50, LevelPlannerService.quantity(rich, limits, p, BigDecimal.ONE))
    }

    @Test
    fun `quantity is zero when one share risks more than the budget`() {
        val p = LevelPlan(bd("70000"), bd("66000"), bd("77000"), null, null, null) // 위험 4,000 / 예산 6,000 -> 1주
        assertEquals(1, LevelPlannerService.quantity(exits, limits, p, BigDecimal.ONE))
        val wide = LevelPlan(bd("300000"), bd("276000"), bd("330000"), null, null, null) // 위험 24,000 > 6,000
        assertEquals(0, LevelPlannerService.quantity(exits, limits, wide, BigDecimal.ONE))
    }

    @Test
    fun `quantity converts a us price to won and honors the halving factor`() {
        val p = LevelPlan(bd("100"), bd("95"), bd("110"), null, null, null) // 위험 5달러 = 7,000원(1400)
        assertEquals(0, LevelPlannerService.quantity(exits, limits, p, bd("1400")))
        val cheap = LevelPlan(bd("20"), bd("19"), bd("22"), null, null, null) // 위험 1,400원 -> 4주, 한도 500000/28000=17
        assertEquals(4, LevelPlannerService.quantity(exits, limits, cheap, bd("1400")))
        assertEquals(2, LevelPlannerService.quantity(exits, limits, cheap, bd("1400"), bd("0.5")))
    }

    // 추적 손절

    private val day0 = LocalDate.of(2026, 11, 16)

    private fun held(
        stop: String = "95",
        high: String? = null,
        trailing: Boolean = false,
    ) = Position(
        PaperBook.RULES,
        Symbol("AAA"),
        Market.US,
        10,
        bd("100"),
        BigDecimal.ZERO,
        Instant.parse("2026-11-16T15:00:00Z"),
        "entry.breakout",
        OrderId("e1"),
        exitPolicy = ExitPolicy.LEVEL,
        stopPrice = bd(stop),
        targetPrice = bd("112"),
        entryAtr = bd("2"),
        highestClose = high?.let(::bd),
        trailing = trailing,
    )

    private fun close(
        offset: Long,
        price: String,
    ) = DailyClose(day0.plusDays(offset), bd(price))

    @Test
    fun `no trailing before the close reaches entry plus one atr`() {
        // 시작선 = 100 + 1.0 x 2 = 102.
        val u = TrailingStopService.update(exits, held(), listOf(close(0, "101")))
        assertNotNull(u)
        assertFalse(u.trailing)
        assertEquals(bd("95"), u.stopPrice)
        assertEquals(bd("101"), u.highestClose)
    }

    @Test
    fun `trailing starts at the threshold and the stop follows the highest close minus two atr`() {
        val first = TrailingStopService.update(exits, held(), listOf(close(0, "101"), close(1, "103")))!!
        assertTrue(first.trailing)
        assertEquals(bd("99.00"), first.stopPrice) // 103 - 2 x 2
        val second = TrailingStopService.update(exits, first, listOf(close(0, "101"), close(1, "103"), close(2, "108")))!!
        assertEquals(bd("104.00"), second.stopPrice)
        assertEquals(bd("108"), second.highestClose)
    }

    @Test
    fun `the stop never moves down`() {
        val raised = TrailingStopService.update(exits, held(), listOf(close(0, "110")))!!
        assertEquals(bd("106.00"), raised.stopPrice)
        // 종가가 되돌아와도(최고 종가는 그대로) 손절은 그대로다. 바뀐 것이 없으면 null이다.
        assertNull(TrailingStopService.update(exits, raised, listOf(close(0, "110"), close(1, "104"))))
        // 최고 종가 기록이 없는 보유 종목이 낮은 종가만 보아도 손절은 내려가지 않는다.
        val lower = TrailingStopService.update(exits, held(stop = "99", high = "103", trailing = true), listOf(close(0, "101")))
        assertNull(lower)
    }

    @Test
    fun `closes before the entry day do not count and a fixed position is left alone`() {
        assertNull(TrailingStopService.update(exits, held(), listOf(close(-3, "130"))))
        val old = held().copy(exitPolicy = ExitPolicy.FIXED, stopPrice = null, entryAtr = null)
        assertNull(TrailingStopService.update(exits, old, listOf(close(0, "130"))))
    }

    @Test
    fun `an old position keeps its fixed protective price whatever the new rules say`() {
        val rules = RuleSet(version = "v", primaryModel = "jev", entry = EntryRule(exitPolicy = ExitPolicy.LEVEL))
        val old =
            Position(
                PaperBook.RULES,
                Symbol("BBB"),
                Market.US,
                5,
                bd("100"),
                BigDecimal.ZERO,
                Instant.EPOCH,
                "entry.judgment_sma",
                OrderId("o"),
            )
        assertEquals(bd("95.00"), RuleEvaluatorService.protectiveOrderPrice(rules, old))
        assertEquals(bd("97"), RuleEvaluatorService.protectiveOrderPrice(rules, held(stop = "97")))
    }

    @Test
    fun `an unchanged stop is not rewritten just because the scale differs`() {
        // 손절 99.0, 후보 계산 결과 99.00: 값이 같으면 갱신하지 않는다(null).
        assertNull(TrailingStopService.update(exits, held(stop = "99.0", high = "103.00", trailing = true), listOf(close(0, "101"))))
    }
}
