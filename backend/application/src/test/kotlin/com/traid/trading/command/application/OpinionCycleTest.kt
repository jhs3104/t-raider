package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.Rejection
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.MoodGate
import com.traid.trading.command.domain.vo.MoodInput
import com.traid.trading.command.domain.vo.MoodState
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 의견 경로(C)와 분위기 관문이 엔진 순환을 지나는 길 (ADR-0021 10절). 주문은 한도·비상 정지·단일 주문 게이트를 그대로 지난다. */
class OpinionCycleTest {
    private val model = "ollama:qwen3:30b"

    private fun rig(
        scope: TradingScope = TradingScope.INDEX_MEMBERS,
        gate: Boolean = true,
    ) = Rig(
        rules =
            RuleSet(
                version = "v3",
                primaryModel = "jev",
                scope = scope,
                opinion = OpinionRule(enabled = true, model = model),
                moodGate = MoodGate(enabled = gate),
            ),
    ).also {
        it.members =
            IndexMembership(
                listOf(
                    IndexMemberSet(
                        "KOSPI200",
                        Market.KR,
                        it.clock.instant().minus(Duration.ofDays(2)),
                        null,
                        listOf(IndexMember("KOSPI200", Market.KR, SAMSUNG, "삼성전자", 20.0)),
                    ),
                ),
            )
        it.price("106")
    }

    private fun Rig.opinion(
        id: String = "op-1",
        action: OpinionAction = OpinionAction.BUY,
        p: String = "0.85",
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
                bd(p),
                bd("0.6"),
                false,
                false,
                clock.instant().minusSeconds(120),
                "c-1",
            )
    }

    private fun Rig.mood(state: MoodState) {
        moods +=
            MoodInput(
                "mood-1",
                Market.KR,
                LocalDate.parse("2026-11-19"),
                "mood-v1",
                state,
                false,
                clock.instant().minus(Duration.ofHours(1)),
            )
    }

    private val Rig.entries get() = store.orders.all().filter { it.kind == OrderKind.ENTRY }

    @Test
    fun aBuyOpinionGoesThroughTheSingleGateAndRecordsItsMessages() {
        val rig = rig()
        rig.opinion()
        rig.mood(MoodState.RISK_ON)
        val report = rig.cycle.run()
        assertEquals(listOf("SENT"), report.intents.map { it.outcome })
        val order = rig.entries.single()
        assertEquals("entry.opinion", order.ruleId)
        assertEquals(listOf("op-1", "mood-1"), order.inputSnapshot.agentMessageIds)
        assertEquals("op-1", order.inputSnapshot.values["opinionMessageId"])
        assertEquals("RISK_ON", order.inputSnapshot.values["moodState"])
        assertEquals(1, rig.broker.submits.size) // 단일 주문 게이트를 지나 증권사(모의)로 한 번
        val sel = assertNotNull(report.selection)
        val path = sel.paths.single { it.id == "entry.opinion" }
        assertEquals(1, path.candidates)
        assertEquals(1, path.entered)
        assertEquals("RISK_ON", sel.moods.single { it.market == Market.KR }.state)
    }

    @Test
    fun oneBuyPerOpinionIdAcrossCycles() {
        val rig = rig()
        rig.opinion()
        rig.mood(MoodState.RISK_ON)
        rig.cycle.run()
        // 주문을 거둬도(체결 없이 취소) 같은 의견으로는 다시 사지 않는다
        rig.store.orders.all().filter { it.kind == OrderKind.ENTRY }.forEach {
            rig.broker.cancel(it.id)
            rig.store.orders.save(it.cancel(rig.clock.instant(), "test"))
        }
        rig.clock.now = rig.clock.now.plusSeconds(20)
        val second = rig.cycle.run()
        assertEquals(1, rig.entries.size)
        val path = second.selection!!.paths.single { it.id == "entry.opinion" }
        assertEquals(mapOf(Rejection.OPINION_USED to 1), path.rejections)
    }

    @Test
    fun riskOffOrAMissingMoodMeansNoNewBuyAndUnreadableViewsMeanNoOpinionBuy() {
        val off = rig()
        off.opinion()
        off.mood(MoodState.RISK_OFF)
        assertTrue(
            off.cycle
                .run()
                .intents
                .isEmpty(),
        )
        val none = rig()
        none.opinion()
        val r = none.cycle.run()
        assertTrue(r.intents.isEmpty())
        assertEquals(
            mapOf(Rejection.MOOD_UNAVAILABLE to 1),
            r.selection!!
                .paths
                .single { it.id == "entry.opinion" }
                .rejections,
        )
        assertEquals(
            "UNAVAILABLE",
            r.selection!!
                .moods
                .single { it.market == Market.KR }
                .state,
        )
        val broken = rig()
        broken.opinion()
        broken.mood(MoodState.RISK_ON)
        broken.opinionsBroken = true
        val b = broken.cycle.run()
        assertTrue(b.intents.isEmpty())
        assertTrue(b.failures.any { it.startsWith("opinions") })
    }

    @Test
    fun sellOpinionsNeverPlaceOrders() {
        val rig = rig()
        rig.opinion(action = OpinionAction.SELL, p = "0.99")
        rig.mood(MoodState.RISK_ON)
        assertTrue(
            rig.cycle
                .run()
                .intents
                .isEmpty(),
        )
        assertTrue(rig.broker.submits.isEmpty())
    }

    @Test
    fun theKillSwitchStillStopsOpinionEntries() {
        val rig = rig()
        rig.opinion()
        rig.mood(MoodState.RISK_ON)
        rig.killed = true
        rig.pauseOnly = true
        rig.cycle.run()
        assertTrue(rig.entries.isEmpty())
    }

    @Test
    fun inTheWatchlistScopeTheOpinionMustBeOnTheWatchlist() {
        val rig = rig(scope = TradingScope.WATCHLIST)
        rig.opinion(symbol = Symbol("000660"))
        rig.mood(MoodState.RISK_ON)
        val r = rig.cycle.run()
        assertTrue(r.intents.isEmpty())
        rig.opinion(id = "op-2")
        assertEquals(
            listOf("entry.opinion"),
            rig.cycle
                .run()
                .intents
                .map { it.ruleId },
        )
    }
}
