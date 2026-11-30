package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.service.CandidateSelectorService
import com.traid.trading.command.domain.service.LimitCheckService
import com.traid.trading.command.domain.service.PositionBookService
import com.traid.trading.command.domain.service.RuleEvaluatorService
import com.traid.trading.command.domain.service.RuleSetValidatorService
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Rejection
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 돌파·지지선 청산 규칙의 값 검증, 체결 때 정책을 옮기는 일, 후보 상한을 두 경로가 나눠 쓰는 일. */
class BreakoutRulesTest {
    private fun bd(s: String) = BigDecimal(s)

    private val limits = TradingLimits()

    // 설정 검증

    @Test
    fun `breakout and level exit values are range checked`() {
        assertFailsWith<IllegalArgumentException> { BreakoutRule(minTouches = 0) }
        assertFailsWith<IllegalArgumentException> { BreakoutRule(breakoutAtr = bd("-0.1")) }
        assertFailsWith<IllegalArgumentException> { BreakoutRule(minVolumeRatio = bd("0.9")) }
        assertFailsWith<IllegalArgumentException> { BreakoutRule(minRewardRisk = bd("0")) }
        assertFailsWith<IllegalArgumentException> { BreakoutRule(maxHoldingTradingDays = 0) }
        assertFailsWith<IllegalArgumentException> { BreakoutRule(lookbackBars = 30) }
        assertFailsWith<IllegalArgumentException> { BreakoutRule(smaDays = 90, lookbackBars = 90) }
        assertFailsWith<IllegalArgumentException> { BreakoutRule(scanMaxPerMarket = 0) }
        assertFailsWith<IllegalArgumentException> { LevelExitRules(minStopPct = bd("8"), maxStopPct = bd("8")) }
        assertFailsWith<IllegalArgumentException> { LevelExitRules(minStopPct = bd("9"), maxStopPct = bd("8")) }
        assertFailsWith<IllegalArgumentException> { LevelExitRules(fallbackStopPct = bd("9")) }
        assertFailsWith<IllegalArgumentException> { LevelExitRules(fallbackStopPct = bd("1")) }
        assertFailsWith<IllegalArgumentException> { LevelExitRules(trailAtr = bd("0")) }
        assertFailsWith<IllegalArgumentException> { LevelExitRules(riskBudgetKrw = bd("0")) }
        assertFailsWith<IllegalArgumentException> { LevelExitRules(maxStopPct = bd("31")) }
    }

    @Test
    fun `the defaults are the ones the user chose`() {
        val b = BreakoutRule()
        assertEquals(2, b.minTouches)
        assertEquals(0, b.breakoutAtr.compareTo(bd("0.2")))
        assertEquals(0, b.minVolumeRatio.compareTo(bd("1.5")))
        assertEquals(0, b.minRewardRisk.compareTo(bd("1.5")))
        assertEquals(10, b.maxHoldingTradingDays)
        val e = LevelExitRules()
        assertEquals(0, e.stopAtr.compareTo(bd("0.5")))
        assertEquals(0, e.minStopPct.compareTo(bd("2")))
        assertEquals(0, e.maxStopPct.compareTo(bd("8")))
        assertEquals(0, e.fallbackStopPct.compareTo(bd("5")))
        assertEquals(0, e.fallbackTargetPct.compareTo(bd("10")))
        assertEquals(0, e.trailStartAtr.compareTo(bd("1")))
        assertEquals(0, e.trailAtr.compareTo(bd("2")))
        assertEquals(0, e.riskBudgetKrw.compareTo(bd("15000")))
    }

    @Test
    fun `the code defaults keep the old meaning and only the shipped file widens them`() {
        assertEquals(30, BreakoutRule().scanMaxPerMarket)
        assertEquals(30, SelectionOptions().backtestMembers)
        assertEquals(100, SelectionOptions.BACKTEST_MAX_PER_MARKET)
        assertEquals(200, SelectionOptions.BACKTEST_MAX)
        val rules = RuleSet(version = "v", primaryModel = "jev")
        assertEquals(false, rules.judgmentNeedsCandles)
        assertEquals(true, rules.copy(entry = EntryRule(exitPolicy = ExitPolicy.LEVEL)).judgmentNeedsCandles)
        assertEquals(false, rules.copy(breakout = BreakoutRule(exitPolicy = ExitPolicy.LEVEL)).judgmentNeedsCandles)
    }

    @Test
    fun `an inconsistent combination is a validator problem`() {
        val ok =
            RuleSet(
                version = "v",
                primaryModel = "jev",
                breakout = BreakoutRule(enabled = true, exitPolicy = ExitPolicy.LEVEL),
            )
        assertTrue(RuleSetValidatorService.problems(ok, limits).isEmpty())
        val watchlist = ok.copy(scope = TradingScope.WATCHLIST)
        assertTrue(RuleSetValidatorService.problems(watchlist, limits).any { "breakout.enabled requires scope" in it })
        val rich = ok.copy(levelExits = LevelExitRules(riskBudgetKrw = bd("40000")))
        assertTrue(RuleSetValidatorService.problems(rich, limits).any { "riskBudgetKrw exceeds limits.dailyLossKrw" in it })
        // 지지선 청산을 쓰는 경로가 없으면 값이 서로 어긋나도 막지 않는다(쓰지 않는 값이다).
        assertTrue(
            RuleSetValidatorService.problems(rich.copy(breakout = rich.breakout.copy(exitPolicy = ExitPolicy.FIXED)), limits).isEmpty(),
        )
        // 판정 경로만 지지선 청산을 써도 같은 검사가 걸린다.
        val viaJudgment =
            rich.copy(
                breakout = rich.breakout.copy(exitPolicy = ExitPolicy.FIXED),
                entry = rich.entry.copy(exitPolicy = ExitPolicy.LEVEL),
            )
        assertTrue(RuleSetValidatorService.problems(viaJudgment, limits).any { "riskBudgetKrw exceeds limits.dailyLossKrw" in it })
    }

    // 체결로 정책을 옮긴다

    private val t0 = Instant.parse("2026-11-19T01:00:00Z")
    private val sym = Symbol("005930")

    private fun buy(values: Map<String, String>): Pair<Order, Fill> {
        val intent =
            OrderIntent(
                "entry.breakout",
                OrderKind.ENTRY,
                sym,
                Market.KR,
                Side.BUY,
                10,
                bd("100"),
                bd("100"),
                bd("1000"),
                InputSnapshot(t0, values),
            )
        val st =
            LimitCheckService.stateOf(
                intent,
                Portfolio(),
                DailyLedger(LocalDate.of(2026, 11, 19)),
                limits,
                BigDecimal.ONE,
                UnsettledFx.NONE,
            )
        val order = Order.create(intent, OrderId("o1"), st, t0)
        val fill = Fill("f1", OrderId("o1"), sym, Market.KR, Side.BUY, 10, bd("101"), bd("1"), t0.plusSeconds(60), true)
        return order to fill
    }

    @Test
    fun `a level entry fill opens a position that carries its plan`() {
        val values =
            mapOf(
                PlanKeys.EXIT_POLICY to "LEVEL",
                PlanKeys.STOP_PRICE to "94",
                PlanKeys.TARGET_PRICE to "110",
                PlanKeys.ATR to "2.0000",
                PlanKeys.MAX_HOLDING to "10",
            )
        val (o, f) = buy(values)
        val p = assertNotNull(PositionBookService.apply(null, o, f, BigDecimal.ONE).position)
        assertEquals(ExitPolicy.LEVEL, p.exitPolicy)
        assertEquals(bd("94"), p.stopPrice)
        assertEquals(bd("110"), p.targetPrice)
        assertEquals(bd("2.0000"), p.entryAtr)
        assertEquals(bd("101"), p.highestClose)
        assertEquals(10, p.maxHoldingTradingDays)
    }

    @Test
    fun `an entry without a plan or with a half plan opens a fixed position`() {
        val (o, f) = buy(mapOf("probability" to "0.9"))
        val p = assertNotNull(PositionBookService.apply(null, o, f, BigDecimal.ONE).position)
        assertEquals(ExitPolicy.FIXED, p.exitPolicy)
        assertNull(p.stopPrice)
        assertNull(p.maxHoldingTradingDays)
        // 정책은 LEVEL인데 손절이 없으면 손절 없는 보유 종목이 되지 않게 옛 규칙으로 둔다.
        val (o2, f2) = buy(mapOf(PlanKeys.EXIT_POLICY to "LEVEL"))
        val p2 = assertNotNull(PositionBookService.apply(null, o2, f2, BigDecimal.ONE).position)
        assertEquals(ExitPolicy.FIXED, p2.exitPolicy)
        // 정책을 정한 breakout + 옛 규칙(FIXED)은 최대 보유일만 옮긴다.
        val (o3, f3) = buy(mapOf(PlanKeys.EXIT_POLICY to "FIXED", PlanKeys.MAX_HOLDING to "10"))
        val p3 = assertNotNull(PositionBookService.apply(null, o3, f3, BigDecimal.ONE).position)
        assertEquals(ExitPolicy.FIXED, p3.exitPolicy)
        assertEquals(10, p3.maxHoldingTradingDays)
    }

    // 후보 상한

    private val now = Instant.parse("2026-11-19T01:00:00Z")
    private val rules =
        RuleSet(
            version = "v",
            primaryModel = "jev",
            selection = SelectionOptions(maxCandidates = 3),
            breakout = BreakoutRule(enabled = true),
        )

    private fun member(code: String) = IndexMember("KOSPI200", Market.KR, Symbol(code), "n$code", 1.0)

    private val membership =
        IndexMembership(
            listOf(
                IndexMemberSet(
                    "KOSPI200",
                    Market.KR,
                    now.minus(Duration.ofDays(1)),
                    null,
                    listOf("000001", "000002", "000003", "000004", "000005").map(::member),
                ),
            ),
        )

    private fun hit(
        code: String,
        ratio: Double,
    ) = BreakoutHit(
        Symbol(code),
        Market.KR,
        "n$code",
        LocalDate.of(2026, 11, 18),
        BreakoutKind.RESISTANCE,
        98.0,
        2,
        100.0,
        2.0,
        ratio,
        95.0,
        listOf(95.0),
    )

    private val judged =
        EntrySelection(
            candidates = listOf(EntryCandidate(Symbol("000001"), Market.KR, "n1", "j1", bd("0.9"), now)),
            judgments = emptyList(),
            markets = emptyList(),
            qualified = 1,
            passedMembership = 1,
            rejections = emptyMap(),
        )

    @Test
    fun `the candidate cap is shared and judgment candidates keep their place`() {
        val hits = listOf(hit("000002", 1.6), hit("000003", 3.0), hit("000004", 2.0))
        val merged = CandidateSelectorService.addBreakouts(rules, judged, hits, membership, now)
        // 상한 3: 판정 후보 1개 + 거래량 비율이 큰 신호 2개.
        assertEquals(listOf("000001", "000003", "000004"), merged.candidates.map { it.symbol.value })
        assertEquals(listOf("000003", "000004"), merged.breakouts.map { it.symbol.value })
        assertEquals(1, merged.breakoutRejections[Rejection.OVER_CAP])
    }

    @Test
    fun `a breakout hit needs a current index member an open market and a free symbol`() {
        val stranger = hit("999999", 5.0)
        val taken = hit("000001", 5.0)
        val held = hit("000005", 5.0)
        val merged =
            CandidateSelectorService.addBreakouts(rules, judged, listOf(stranger, taken, held), membership, now, skip = {
                it.symbol.value ==
                    "000005"
            })
        assertTrue(merged.breakouts.isEmpty())
        assertEquals(1, merged.breakoutRejections[Rejection.NOT_INDEX_MEMBER])
        assertEquals(1, merged.breakoutRejections[Rejection.TAKEN_BY_OTHER_PATH])
        assertEquals(1, merged.breakoutRejections[Rejection.ALREADY_HELD_OR_OPEN])
        val closed =
            CandidateSelectorService.addBreakouts(
                rules,
                judged,
                listOf(hit("000002", 2.0)),
                membership,
                now,
                open = setOf(Market.US),
            )
        assertEquals(1, closed.breakoutRejections[Rejection.MARKET_CLOSED])
        // 구성 종목이 낡았으면 신호도 쓰지 않는다.
        val stale =
            CandidateSelectorService.addBreakouts(
                rules,
                judged,
                listOf(hit("000002", 2.0)),
                membership,
                now.plus(Duration.ofDays(30)),
            )
        assertEquals(1, stale.breakoutRejections[Rejection.NOT_INDEX_MEMBER])
    }

    @Test
    fun `rule ids must be distinct`() {
        val ok = RuleSet(version = "v", primaryModel = "jev")
        assertTrue(RuleSetValidatorService.problems(ok, limits).isEmpty())
        val sameEntry = ok.copy(breakout = BreakoutRule(id = ok.entry.id))
        assertTrue(RuleSetValidatorService.problems(sameEntry, limits).any { "entry.judgment_sma" in it && "more than once" in it })
        val clash = ok.copy(entry = ok.entry.copy(id = RuleEvaluatorService.PROTECTIVE_LEVEL))
        assertTrue(RuleSetValidatorService.problems(clash, limits).any { "protective.level_stop" in it })
    }
}
