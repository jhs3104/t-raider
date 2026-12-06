package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.EntryNewsGate
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.ExitRules
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OpinionInput
import com.traid.trading.command.domain.vo.OpinionRule
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PullbackRule
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ADR-0035 3단계. 일봉은 PullbackPathTest와 같은 합성 데이터다. 마지막 봉에서 삼성전자에 눌림목 신호가 난다. */
class NewsGatePathTest {
    private val hynix = Symbol("000660")
    private val naver = Symbol("035420")
    private val wed = LocalDate.of(2026, 11, 18)
    private val opinionModel = "ollama:qwen3:30b"

    private fun bd(v: Int) = BigDecimal(v)

    private val gated =
        RuleSet(
            version = "v-news",
            primaryModel = "jev",
            scope = TradingScope.INDEX_MEMBERS,
            entry = EntryRule(enabled = false),
            exit = ExitRules(negativeJudgmentMinProbability = null, opinionSellMinProbability = null),
            pullback = PullbackRule(enabled = true),
            opinion = OpinionRule(model = opinionModel, promptVersion = "opinion-v3"),
            entryNewsGate = EntryNewsGate(enabled = true),
        )

    private val shape: List<Int> =
        (0 until 75).map { 5_000 + 50 * it } +
            listOf(8_650, 8_600, 8_550, 8_500, 8_450, 8_400, 8_350, 8_300, 8_250, 8_200, 8_150, 8_150, 8_150, 8_150) +
            8_300

    private fun candles(closes: List<Int>): List<DailyCandle> =
        closes.mapIndexed { i, close ->
            val open = if (i == 0) close else closes[i - 1]
            DailyCandle(
                wed.minusDays((closes.size - 1 - i).toLong()),
                bd(open),
                bd(maxOf(open, close) + 50),
                bd(minOf(open, close) - 50),
                bd(close),
                bd(1000),
            )
        }

    private fun scene(rig: Rig): Rig {
        rig.watch.clear()
        rig.members =
            IndexMembership(
                listOf(
                    IndexMemberSet(
                        "KOSPI200",
                        Market.KR,
                        rig.clock.now.minus(Duration.ofDays(1)),
                        null,
                        listOf(SAMSUNG, hynix, naver).mapIndexed {
                            i,
                            s,
                            ->
                            IndexMember("KOSPI200", Market.KR, s, "n${s.value}", 100.0 - i)
                        },
                    ),
                ),
            )
        rig.quotes.candles[SAMSUNG] = candles(shape)
        rig.quotes.candles[hynix] = candles(List(100) { 10_000 })
        rig.quotes.candles[naver] = candles(List(100) { 10_000 })
        rig.price("8300")
        rig.quotes.closes[SAMSUNG] = candles(shape).takeLast(20).map { DailyClose(it.date, it.close) }
        return rig
    }

    private fun Rig.holdHynixBelowItsStop() {
        store.positions.save(
            Position(
                PaperBook.RULES,
                symbol = hynix,
                market = Market.KR,
                quantity = 10,
                avgCost = bd(10_000),
                entryFee = BigDecimal.ZERO,
                openedAt = clock.now.minus(Duration.ofDays(1)),
                entryRuleId = "entry.breakout",
                entryOrderId = OrderId("o-old"),
            ),
        )
        price("9000", hynix)
    }

    private fun Rig.sellOpinion(
        id: String = "op-sell",
        p: String = "0.9",
    ) {
        opinions +=
            OpinionInput(
                id,
                SAMSUNG,
                Market.KR,
                opinionModel,
                "opinion-v3",
                OpinionAction.SELL,
                BigDecimal(p),
                BigDecimal("0.6"),
                false,
                false,
                clock.now.minus(Duration.ofHours(5)),
                "cluster-1",
            )
    }

    private val Rig.entries get() = store.orders.all().filter { it.kind == OrderKind.ENTRY }

    private fun CycleReport.pullbackRejections() =
        selection!!
            .paths
            .first { it.id == "entry.pullback" }
            .rejections

    @Test
    fun aNegativeJudgmentBlocksThePullbackEntryButTheSameCycleStillSellsAHoldingAtItsStop() {
        val rig = scene(Rig(rules = gated))
        rig.judge("j-neg", JudgmentDirection.NEGATIVE, "0.9", at = rig.clock.now.minus(Duration.ofHours(20)))
        rig.holdHynixBelowItsStop()
        val reports = (1..3).map { rig.cycle.run() }

        assertTrue(rig.entries.isEmpty(), "the news gate blocks the pullback entry")
        val hynixOrders =
            rig.store.orders
                .all()
                .filter { it.symbol == hynix }
        assertTrue(
            hynixOrders.any {
                it.kind == OrderKind.EXIT && it.ruleId == "exit.stop_loss"
            },
            "the stop-loss exit still goes out: $hynixOrders",
        )
        assertTrue(hynixOrders.any { it.kind == OrderKind.PROTECTIVE }, "the protective order is still placed: $hynixOrders")
        assertEquals(1, reports.last().pullbackRejections()["news_negative"])
        assertTrue(reports.all { it.failures.isEmpty() }, "${reports.map { it.failures }}")
    }

    @Test
    fun aBlockedCandidateIsRecordedWithItsReasonTheJudgmentAndThePlan() {
        val rig = scene(Rig(rules = gated))
        rig.judge("j-neg", JudgmentDirection.NEGATIVE, "0.9", at = rig.clock.now.minus(Duration.ofHours(20)))
        repeat(3) { rig.cycle.run() }

        val block = rig.newsGateBlocks.records.single()
        assertEquals(1, rig.newsGateBlocks.calls, "later cycles read the stored block and do not hand it over again")
        assertEquals(wed, block.barDate, "the last completed bar the signal came from")
        assertEquals(rig.clock.now, block.at, "the cycle time")
        assertEquals("news_negative", block.reason)
        assertEquals("j-neg", block.evidence.id)
        assertEquals("jev", block.evidence.modelId)
        assertEquals(0, BigDecimal("0.9").compareTo(block.evidence.probability))
        assertEquals("v-news", block.rulesVersion)
        assertEquals("entry.pullback", block.intent.ruleId)
        assertEquals(SAMSUNG, block.intent.symbol)
        assertEquals("pullback:005930:2026-11-18", block.intent.snapshot.values["hitId"])
        assertEquals("LEVEL", block.intent.snapshot.values["exitPolicy"])
        assertTrue(
            block.intent.snapshot.values
                .containsKey("stopPrice") &&
                block.intent.snapshot.values
                    .containsKey("targetPrice"),
        )
    }

    @Test
    fun aSellOpinionOfTheFixedModelBlocksAndIsRecorded() {
        val rig = scene(Rig(rules = gated))
        rig.sellOpinion()
        val report = (1..2).map { rig.cycle.run() }.last()
        assertTrue(rig.entries.isEmpty())
        assertEquals(1, report.pullbackRejections()["opinion_sell"])
        val block = rig.newsGateBlocks.records.single()
        assertEquals("opinion_sell", block.reason)
        assertEquals("op-sell", block.evidence.id)
        assertEquals("opinion-v3", block.evidence.promptVersion)
    }

    @Test
    fun withoutConfidentBadNewsTheEntryGoesThroughAndKeepsTheIdsTheGateSaw() {
        val rig = scene(Rig(rules = gated))
        rig.judge("j-weak", JudgmentDirection.NEGATIVE, "0.7", at = rig.clock.now.minus(Duration.ofHours(1)))
        rig.sellOpinion("op-weak", "0.6")
        repeat(2) { rig.cycle.run() }
        val entry = rig.entries.single()
        assertEquals("entry.pullback", entry.ruleId)
        assertEquals("j-weak", entry.inputSnapshot.values["newsGateJudgmentIds"])
        assertEquals("op-weak", entry.inputSnapshot.values["newsGateOpinionIds"])
        assertTrue(entry.inputSnapshot.judgmentIds.isEmpty())
        assertTrue(rig.newsGateBlocks.records.isEmpty())
    }

    @Test
    fun unreadableNewsInputsBlockEntriesButExitsStillGo() {
        val judgments = PointInTimeJudgments().also { it.recentBroken = true }
        val rig = scene(Rig(rules = gated, judgmentSource = judgments))
        rig.holdHynixBelowItsStop()
        val report = (1..2).map { rig.cycle.run() }.last()
        assertTrue(rig.entries.isEmpty(), "no news inputs, no buys")
        assertTrue(report.failures.any { it.startsWith("newsGate") }, "got ${report.failures}")
        assertEquals(1, report.pullbackRejections()["news_gate_unknown"])
        assertTrue(
            rig.store.orders
                .all()
                .any { it.symbol == hynix && it.kind == OrderKind.EXIT },
        )
        assertTrue(rig.newsGateBlocks.records.isEmpty(), "an unknown gate is not a news block")

        val noSource = scene(Rig(rules = gated, recentJudgments = null))
        repeat(2) { noSource.cycle.run() }
        assertTrue(noSource.entries.isEmpty(), "a cycle wired without the judgment source cannot open the gate")
    }

    @Test
    fun withTheGateOffTheCycleNeitherReadsNorBlocks() {
        val judgments = PointInTimeJudgments().also { it.recentBroken = true }
        val rig = scene(Rig(rules = gated.copy(entryNewsGate = EntryNewsGate()), judgmentSource = judgments))
        judgments.all +=
            com.traid.trading.command.domain.vo.JudgmentInput(
                "j-neg",
                SAMSUNG,
                Market.KR,
                JudgmentDirection.NEGATIVE,
                BigDecimal("0.99"),
                "jev",
                rig.clock.now.minus(Duration.ofHours(1)),
                false,
                false,
                false,
                true,
            )
        val reports = (1..2).map { rig.cycle.run() }
        assertEquals(listOf("entry.pullback"), rig.entries.map { it.ruleId })
        assertTrue(reports.all { it.failures.isEmpty() }, "the broken source is never read while the gate is off")
        assertTrue(
            rig.entries
                .single()
                .inputSnapshot.values.keys
                .none { it.startsWith("newsGate") },
        )
    }

    @Test
    fun aBlockedCandidateStaysBlockedForItsBarDateAfterTheNewsIsGone() {
        val judgments = PointInTimeJudgments()
        val rig = scene(Rig(rules = gated, judgmentSource = judgments))
        rig.judge("j-neg", JudgmentDirection.NEGATIVE, "0.9", at = rig.clock.now.minus(Duration.ofHours(20)))
        repeat(2) { rig.cycle.run() }
        assertEquals(1, rig.newsGateBlocks.records.size)

        judgments.all.clear()
        val report = (1..2).map { rig.cycle.run() }.last()
        assertTrue(rig.entries.isEmpty(), "a signal is never both blocked and bought")
        assertEquals(1, report.pullbackRejections()["news_negative"], "the stored reason")
        assertEquals(1, rig.newsGateBlocks.records.size)
    }

    @Test
    fun anUnreadableBlockTableClosesTheGate() {
        val rig = scene(Rig(rules = gated))
        rig.newsGateBlocks.readBroken = true
        rig.holdHynixBelowItsStop()
        val report = (1..2).map { rig.cycle.run() }.last()
        assertTrue(rig.entries.isEmpty())
        assertEquals(1, report.pullbackRejections()["news_gate_unknown"])
        assertTrue(report.failures.any { it.startsWith("newsGate") }, "got ${report.failures}")
        assertTrue(
            rig.store.orders
                .all()
                .any { it.symbol == hynix && it.kind == OrderKind.EXIT },
        )
    }

    @Test
    fun nothingIsRecordedWhileEntriesAreBlockedAnyway() {
        val paused = scene(Rig(rules = gated))
        paused.judge("j-neg", JudgmentDirection.NEGATIVE, "0.9", at = paused.clock.now.minus(Duration.ofHours(20)))
        paused.cycle.run()
        assertEquals(0, paused.newsGateBlocks.calls, "the first cycle only scans")
        paused.killed = true
        paused.pauseOnly = true
        val pausedReport = (1..2).map { paused.cycle.run() }.last()
        assertEquals(1, pausedReport.pullbackRejections()["news_negative"], "the candidate is still evaluated")
        assertEquals(0, paused.newsGateBlocks.calls, "PAUSE_ENTRIES: no buy would go out anyway, so it is not a gate block")

        val gateClosed = scene(Rig(rules = gated))
        gateClosed.judge("j-neg", JudgmentDirection.NEGATIVE, "0.9", at = gateClosed.clock.now.minus(Duration.ofHours(20)))
        gateClosed.cycle.run()
        gateClosed.entryGateReason = "daily loss limit"
        val closedReport = (1..2).map { gateClosed.cycle.run() }.last()
        assertEquals(1, closedReport.pullbackRejections()["news_negative"])
        assertEquals(0, gateClosed.newsGateBlocks.calls, "EntryGate closed")

        gateClosed.entryGateReason = null
        repeat(2) { gateClosed.cycle.run() }
        assertEquals(1, gateClosed.newsGateBlocks.records.size, "recorded once entries are allowed again")
    }

    @Test
    fun aFailureInsideTheNewsDecisionClosesOnlyThatEntryAndTheStopStillGoesOut() {
        val exploding =
            RecentJudgmentSource { _, _ ->
                object : AbstractList<com.traid.trading.command.domain.vo.JudgmentInput>() {
                    override val size: Int get() = throw IllegalStateException("forced")

                    override fun get(index: Int) = throw IndexOutOfBoundsException()
                }
            }
        val rig = scene(Rig(rules = gated, recentJudgments = exploding))
        rig.holdHynixBelowItsStop()
        val report = (1..2).map { rig.cycle.run() }.last()
        assertTrue(rig.entries.isEmpty())
        assertEquals(1, report.pullbackRejections()["news_gate_unknown"])
        assertTrue(report.failures.any { it.startsWith("newsGate ${SAMSUNG.value}") }, "got ${report.failures}")
        assertTrue(report.failures.none { it.startsWith("evaluate") }, "the evaluation itself does not fail: ${report.failures}")
        val hynixOrders =
            rig.store.orders
                .all()
                .filter { it.symbol == hynix }
        assertTrue(hynixOrders.any { it.kind == OrderKind.EXIT && it.ruleId == "exit.stop_loss" }, "$hynixOrders")
        assertTrue(hynixOrders.any { it.kind == OrderKind.PROTECTIVE }, "$hynixOrders")
    }
}
