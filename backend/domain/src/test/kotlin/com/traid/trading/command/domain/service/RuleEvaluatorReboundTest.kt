package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.LevelExitRules
import com.traid.trading.command.domain.vo.MarketSnapshot
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.ReboundRule
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.SymbolSnapshot
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 반등 경로(ADR-0024 2절, 백테스트 전용)의 주문 단계와 규칙 검증을 시험한다. */
class RuleEvaluatorReboundTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z") // 목 10:00 KST
    private val sym = Symbol("005930")
    private val wed = LocalDate.of(2026, 11, 18)
    private val limits = TradingLimits()
    private val rules =
        RuleSet(
            version = "v1",
            primaryModel = "jev",
            entry = EntryRule(enabled = false),
            rebound = ReboundRule(enabled = true),
        )

    private fun bd(s: String) = BigDecimal(s)

    private val hit =
        ReboundHit(
            symbol = sym,
            market = Market.KR,
            name = "삼성전자",
            barDate = wed,
            close = 7300.0,
            atr = 264.0,
            sma = 7160.0,
            peakClose = 10000.0,
            troughClose = 7000.0,
            swingLow = 6900.0,
            levels = listOf(6900.0, 7100.0, 9000.0),
        )

    private fun snapshot(last: String = "7300") =
        MarketSnapshot(
            now,
            mapOf(sym to SymbolSnapshot(sym, Market.KR, bd(last), now.minusSeconds(10), emptyList())),
            setOf(sym),
            bd("1400"),
            breakoutSymbols = setOf(sym),
        )

    private fun eval(
        r: RuleSet = rules,
        snap: MarketSnapshot = snapshot(),
        portfolio: Portfolio = Portfolio(),
    ) = RuleEvaluatorService.evaluateDetailed(r, snap, RuleInputs(emptyList(), rebounds = listOf(hit)), portfolio, now, limits)

    @Test
    fun aReboundHitBecomesAnEntryWithAStopBelowTheSwingLow() {
        val i = eval().intents.single()
        assertEquals("entry.rebound", i.ruleId)
        assertEquals(OrderKind.ENTRY, i.kind)
        assertEquals(Side.BUY, i.side)
        val v = i.snapshot.values
        assertEquals("rebound", v[PlanKeys.PATH])
        assertEquals("rebound:005930:2026-11-18", v[PlanKeys.HIT_ID])
        assertEquals("LEVEL", v[PlanKeys.EXIT_POLICY])
        // 손절 = 저점 6900 - 0.5 x ATR 264 = 6768. 저점과 진입가 사이의 다른 선(7100)은 손절의 기준이 아니다.
        assertEquals("6768", v[PlanKeys.STOP_PRICE])
        assertEquals("6900", v["support"])
        // 목표 = 진입가 위 가장 가까운 저항선.
        assertEquals("9000", v[PlanKeys.TARGET_PRICE])
        assertEquals("10", v[PlanKeys.MAX_HOLDING])
        assertEquals("6900.0000", v["swingLow"])
        assertEquals("10000.0000", v["peakClose"])
        assertEquals("7000.0000", v["troughClose"])
        // 수량 = min(종목당 한도 500,000 / 7300 = 68, 위험 예산 15,000 / (7300 - 6768) = 28)
        assertEquals(28, i.quantity)
        assertTrue(i.snapshot.judgmentIds.isEmpty())
    }

    @Test
    fun aSwitchedOffPathIgnoresTheHits() {
        val r = eval(rules.copy(rebound = ReboundRule(enabled = false)))
        assertTrue(r.intents.isEmpty())
        assertTrue(r.reboundRejections.isEmpty())
    }

    @Test
    fun aPriceAtOrBelowTheSwingLowIsNotBought() {
        val r = eval(snap = snapshot("6900"))
        assertTrue(r.intents.isEmpty())
        assertEquals(mapOf("below_rebound_low" to 1), r.reboundRejections)
    }

    @Test
    fun theSameHitIsNotBoughtTwiceAndAHeldSymbolIsSkipped() {
        val used = eval(portfolio = Portfolio(usedBreakoutHitIds = setOf("rebound:005930:2026-11-18")))
        assertEquals(mapOf("rebound_already_used" to 1), used.reboundRejections)
        val held = eval(portfolio = Portfolio(openBuySymbols = setOf(sym)))
        assertEquals(mapOf("held_or_order_open" to 1), held.reboundRejections)
    }

    @Test
    fun withFixedExitsTheQuantityIsTheTargetAmount() {
        val i = eval(rules.copy(rebound = ReboundRule(enabled = true, exitPolicy = ExitPolicy.FIXED))).intents.single()
        assertEquals("FIXED", i.snapshot.values[PlanKeys.EXIT_POLICY])
        assertEquals(41, i.quantity) // 300,000 / 7300
    }

    // 규칙 검증 (fail closed)

    @Test
    fun theEngineRulesFileMayNotSwitchTheReboundPathOn() {
        val live = rules.copy(entry = EntryRule())
        val problems = RuleSetValidatorService.problems(live, limits)
        assertTrue(problems.any { "rebound.enabled is backtest-only" in it }, "got $problems")
        // 백테스트가 한 번의 실행에만 쓰는 사본에서는 켤 수 있다.
        assertTrue(RuleSetValidatorService.problems(live, limits, backtestVariant = true).isEmpty())
        // 꺼져 있으면 문제가 없다.
        assertTrue(RuleSetValidatorService.problems(live.copy(rebound = ReboundRule()), limits).isEmpty())
    }

    @Test
    fun theReboundPathNeedsIndexMembersAndItsOwnRuleId() {
        val watchlist = rules.copy(scope = TradingScope.WATCHLIST)
        assertTrue(
            RuleSetValidatorService.problems(watchlist, limits, backtestVariant = true).any { "rebound.enabled requires scope" in it },
        )
        val clash = rules.copy(rebound = ReboundRule(enabled = true, id = "entry.breakout"))
        assertTrue(
            RuleSetValidatorService
                .problems(
                    clash,
                    limits,
                    backtestVariant = true,
                ).any { "entry.breakout" in it && "more than once" in it },
        )
        // 꺼진 경로의 ID도 겹치면 안 된다(주문 기록의 열쇠다).
        val offClash = RuleSet(version = "v", primaryModel = "m", rebound = ReboundRule(id = "entry.judgment_sma"))
        assertTrue(RuleSetValidatorService.problems(offClash, limits).any { "more than once" in it })
    }

    @Test
    fun theReboundRiskBudgetIsCheckedAgainstTheLimits() {
        val rich = rules.copy(levelExits = LevelExitRules(riskBudgetKrw = bd("40000")))
        assertTrue(
            RuleSetValidatorService
                .problems(
                    rich,
                    limits,
                    backtestVariant = true,
                ).any { "riskBudgetKrw exceeds limits.dailyLossKrw" in it },
        )
        assertEquals(ExitPolicy.FIXED, rules.withExitPolicyForAllPaths(ExitPolicy.FIXED).rebound.exitPolicy)
    }
}
