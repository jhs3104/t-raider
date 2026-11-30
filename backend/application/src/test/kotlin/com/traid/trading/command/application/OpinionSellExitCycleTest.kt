package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.RuleEvaluatorService
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.ExitRules
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OpinionInput
import com.traid.trading.command.domain.vo.OpinionRule
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ADR-0032: 진입 경로 C가 꺼져 있어도 exit.opinion_sell이 켜져 있으면 의견을 읽는다. */
class OpinionSellExitCycleTest {
    private val model = "ollama:qwen3:30b"
    private val hynix = Symbol("000660")

    private fun rig(sellExit: Boolean = true) =
        Rig(
            rules =
                RuleSet(
                    version = "v32",
                    primaryModel = "jev",
                    scope = TradingScope.WATCHLIST,
                    opinion = OpinionRule(enabled = false, model = model),
                    exit = ExitRules(opinionSellMinProbability = if (sellExit) bd("0.8") else null),
                ),
        )

    private fun Rig.opinion(
        id: String,
        action: OpinionAction,
        symbol: Symbol = SAMSUNG,
    ) {
        opinions +=
            OpinionInput(
                id,
                symbol,
                Market.KR,
                model,
                "opinion-v2",
                action,
                bd("0.9"),
                bd("0.6"),
                false,
                false,
                clock.instant().minusSeconds(60),
                "c-1",
            )
    }

    private fun Rig.later() {
        clock.now = clock.now.plus(Duration.ofMinutes(5))
    }

    @Test
    fun aSellOpinionExitsAHeldSymbolWhileTheOpinionEntryPathStaysOff() {
        val rig = rig()
        rig.enter()
        rig.watch += Instrument(hynix, Market.KR, "SK하이닉스")
        val days = generateSequence(LocalDate.of(2026, 11, 18)) { it.minusDays(1) }.take(20).toList().reversed()
        rig.quotes.closes[hynix] = days.mapIndexed { i, d -> DailyClose(d, if (i == 19) bd("105") else bd("100")) }
        rig.price("106", hynix)
        rig.later()
        rig.opinion("op-sell", OpinionAction.SELL)
        rig.opinion("op-buy", OpinionAction.BUY, hynix)
        val report = rig.cycle.run()
        assertTrue(report.failures.isEmpty(), report.failures.toString())
        val exit =
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.EXIT }
        assertEquals(RuleEvaluatorService.OPINION_SELL, exit.ruleId)
        assertEquals(listOf("op-sell"), exit.inputSnapshot.agentMessageIds)
        assertTrue(
            rig.store.orders
                .all()
                .none { it.kind == OrderKind.ENTRY && it.symbol == hynix },
        )
    }

    @Test
    fun anUnreadableOpinionViewStillLetsTheStopLossOut() {
        val rig = rig()
        rig.enter()
        rig.later()
        rig.opinionsBroken = true
        rig.price("100.5")
        val report = rig.cycle.run()
        assertTrue(report.failures.any { it.startsWith("opinions:") }, report.failures.toString())
        val exit =
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.EXIT }
        assertEquals(RuleEvaluatorService.STOP_LOSS, exit.ruleId)
        assertEquals("SENT", report.intents.single { it.ruleId == RuleEvaluatorService.STOP_LOSS }.outcome)
    }

    @Test
    fun withTheRuleOffAndTheEntryPathOffOpinionsAreNotRead() {
        val rig = rig(sellExit = false)
        rig.enter()
        rig.later()
        rig.opinionsBroken = true
        rig.opinion("op-sell", OpinionAction.SELL)
        val report = rig.cycle.run()
        assertTrue(report.failures.none { it.startsWith("opinions") }, report.failures.toString())
        assertTrue(
            rig.store.orders
                .all()
                .none { it.kind == OrderKind.EXIT },
        )
    }
}
