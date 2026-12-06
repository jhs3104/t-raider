package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.RuleEvaluatorService
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IndexScopeCycleTest {
    private val hynix = Symbol("000660")
    private val naver = Symbol("035420")

    private fun rig(options: SelectionOptions = SelectionOptions()) =
        Rig(rules = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.INDEX_MEMBERS, selection = options)).also {
            it.watch.clear()
        }

    private fun Rig.setAll(symbols: List<Symbol>) {
        members =
            IndexMembership(
                listOf(
                    IndexMemberSet(
                        "KOSPI200",
                        Market.KR,
                        clock.now.minus(Duration.ofDays(3)),
                        null,
                        symbols.map { IndexMember("KOSPI200", Market.KR, it, "n${it.value}", 1.0) },
                    ),
                ),
            )
    }

    private fun Rig.stock(
        symbol: Symbol,
        last: String = "106",
    ) {
        val days = generateSequence(LocalDate.of(2026, 11, 18)) { it.minusDays(1) }.take(20).toList().reversed()
        quotes.closes[symbol] = days.mapIndexed { i, d -> DailyClose(d, if (i == 19) bd("105") else bd("100")) }
        price(last, symbol)
    }

    private val Rig.entries get() = store.orders.all().filter { it.kind == OrderKind.ENTRY }

    @Test
    fun theEngineBuysAMemberWithAJudgmentEvenThoughTheWatchlistIsEmpty() {
        val rig = rig()
        rig.setAll(listOf(SAMSUNG))
        rig.stock(SAMSUNG)
        rig.judge()
        val report = rig.cycle.run()
        assertEquals(listOf("SENT"), report.intents.map { it.outcome })
        assertEquals(SAMSUNG, rig.entries.single().symbol)
        val sel = assertNotNull(report.selection)
        assertEquals("INDEX_MEMBERS", sel.scope)
        assertEquals(1, sel.qualified)
        assertEquals(1, sel.passedMembership)
        assertEquals(1, sel.entered)
        assertEquals(0, sel.rejected)
        assertEquals(listOf("005930"), sel.candidates)
    }

    @Test
    fun aNonMemberWithAStrongJudgmentIsNeverBoughtOrEvenQuoted() {
        val rig = rig()
        rig.setAll(listOf(SAMSUNG))
        rig.stock(SAMSUNG)
        rig.stock(hynix)
        rig.judge("j1", symbol = SAMSUNG)
        rig.judge("j2", symbol = hynix, p = "0.99")
        val report = rig.cycle.run()
        assertEquals(listOf(SAMSUNG), rig.entries.map { it.symbol })
        assertFalse(hynix in rig.quotes.priceCalls, "only candidates, held and open-order symbols are quoted")
        val sel = assertNotNull(report.selection)
        assertEquals(2, sel.qualified)
        assertEquals(1, sel.passedMembership)
        assertEquals(1, sel.entered)
        assertEquals(1, sel.rejected)
        assertEquals(mapOf(Rejection.NOT_INDEX_MEMBER to 1), sel.rejections)
        assertEquals(listOf(listOf(SAMSUNG)), rig.candidateHints.map { hint -> hint.map { it.symbol } })
    }

    @Test
    fun aHeldStockThatLeftTheIndexIsStillManagedAndExits() {
        val rig = rig()
        rig.setAll(listOf(SAMSUNG))
        rig.stock(SAMSUNG)
        rig.judge()
        rig.cycle.run()
        rig.cycle.run()
        assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        rig.setAll(listOf(hynix))
        rig.price("100.5")
        rig.quotes.priceCalls.clear()
        rig.cycle.run()
        val exit =
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.EXIT }
        assertEquals(RuleEvaluatorService.STOP_LOSS, exit.ruleId)
        assertEquals(SAMSUNG, exit.symbol)
        assertTrue(SAMSUNG in rig.quotes.priceCalls, "a held stock is quoted whether or not it is a member")
        assertEquals(
            1,
            rig.store.orders
                .all()
                .count { it.kind == OrderKind.PROTECTIVE },
        )
    }

    @Test
    fun staleMembershipStopsEntriesButExitsAndProtectionKeepRunning() {
        val rig = rig()
        rig.setAll(listOf(SAMSUNG))
        rig.stock(SAMSUNG)
        rig.stock(hynix)
        rig.judge()
        rig.cycle.run()
        rig.cycle.run()
        assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        rig.members =
            IndexMembership(
                listOf(
                    IndexMemberSet(
                        "KOSPI200",
                        Market.KR,
                        rig.clock.now.minus(Duration.ofDays(15)),
                        null,
                        listOf(SAMSUNG, hynix).map { IndexMember("KOSPI200", Market.KR, it, "n", 1.0) },
                    ),
                ),
            )
        rig.judge("j2", symbol = hynix, p = "0.99")
        rig.price("100.5")
        val report = rig.cycle.run()
        assertEquals(listOf(SAMSUNG), rig.entries.map { it.symbol }, "no new entry")
        assertEquals(
            RuleEvaluatorService.STOP_LOSS,
            rig.store.orders
                .all()
                .single { it.kind == OrderKind.EXIT }
                .ruleId,
        )
        val sel = assertNotNull(report.selection)
        val kr = sel.markets.single { it.market == Market.KR }
        assertFalse(kr.usable)
        assertTrue(kr.reason!!.contains("older"))
        assertEquals(mapOf(Rejection.MEMBERSHIP_UNUSABLE to 2), sel.rejections)
        assertEquals(0, sel.entered)
    }

    @Test
    fun missingOrUnreadableMembershipAlsoStopsEntriesOnly() {
        val rig = rig()
        rig.stock(SAMSUNG)
        rig.judge()
        val report = rig.cycle.run()
        assertTrue(rig.entries.isEmpty())
        val kr = assertNotNull(report.selection).markets.single { it.market == Market.KR }
        assertFalse(kr.usable)
        assertTrue(kr.reason!!.contains("missing"))

        val broken =
            Rig(rules = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.INDEX_MEMBERS)).also {
                it.watch.clear()
            }
        broken.stock(SAMSUNG)
        broken.judge()
        val cycle =
            RunTradingCycle(
                broken.rules,
                broken.broker,
                broken.gateway,
                broken.fills,
                {
                    com.traid.trading.command.domain.entity
                        .KillSwitchState(com.traid.trading.command.domain.vo.KillLevel.NONE)
                },
                broken.quotes,
                broken.judgmentSource,
                { emptyList() },
                broken.calendar,
                broken.store.orders,
                broken.store.positions,
                broken.portfolios,
                broken.store.status,
                broken.clock,
                EntryGate.OPEN,
                broken.fxSettler,
                membership = { error("db down") },
            )
        val r = cycle.run()
        assertTrue(
            broken.store.orders
                .all()
                .isEmpty(),
        )
        assertTrue(r.failures.any { it.startsWith("membership") })
    }

    @Test
    fun theCandidateCapLimitsQuotesAndKeepsTheHighestProbabilities() {
        val rig = rig(SelectionOptions(maxCandidates = 2))
        val syms = (1..5).map { Symbol("00000$it") }
        rig.setAll(syms)
        syms.forEach { rig.stock(it) }
        syms.forEachIndexed { i, s -> rig.judge("j$i", symbol = s, p = "0.${81 + i}") }
        val report = rig.cycle.run()
        assertEquals(setOf(Symbol("000005"), Symbol("000004")), rig.entries.map { it.symbol }.toSet())
        assertEquals(setOf(Symbol("000005"), Symbol("000004")), rig.quotes.priceCalls.toSet(), "only candidates are quoted")
        val sel = assertNotNull(report.selection)
        assertEquals(5, sel.qualified)
        assertEquals(5, sel.passedMembership)
        assertEquals(2, sel.entered)
        assertEquals(3, sel.rejected)
        assertEquals(mapOf(Rejection.OVER_CAP to 3), sel.rejections)
        assertEquals(2, sel.maxCandidates)
    }

    @Test
    fun rejectionReasonsAreCountedForCandidatesThatDoNotEnter() {
        val rig = rig()
        rig.setAll(listOf(SAMSUNG, hynix, naver))
        rig.stock(SAMSUNG)
        rig.stock(hynix)
        val days = generateSequence(LocalDate.of(2026, 11, 18)) { it.minusDays(1) }.take(20).toList().reversed()
        rig.quotes.closes[naver] = days.mapIndexed { i, d -> DailyClose(d, if (i == 19) bd("90") else bd("100")) }
        rig.price("92", naver)
        rig.judge("a", symbol = SAMSUNG)
        rig.judge("b", symbol = naver)
        rig.judge("c", symbol = hynix)
        val report = rig.cycle.run()
        val sel = assertNotNull(report.selection)
        assertEquals(3, sel.qualified)
        assertEquals(3, sel.passedMembership)
        assertEquals(2, sel.entered, "samsung and hynix pass the SMA test; naver does not")
        assertEquals(1, sel.rejected)
        assertEquals(mapOf(Rejection.NOT_ABOVE_SMA to 1), sel.rejections)
        assertEquals(
            sel,
            rig.store.status
                .find()!!
                .selection,
        )
    }

    @Test
    fun pausedEntriesAreCountedAsBlockedNotEntered() {
        val rig = rig()
        rig.setAll(listOf(SAMSUNG))
        rig.stock(SAMSUNG)
        rig.judge()
        rig.killed = true
        rig.pauseOnly = true
        val report = rig.cycle.run()
        val sel = assertNotNull(report.selection)
        assertEquals(0, sel.entered)
        assertEquals(mapOf(StatusReason.ENTRIES_BLOCKED to 1), sel.rejections)
        assertTrue(rig.entries.isEmpty())
    }

    @Test
    fun aJudgmentWithTheKoreanPrefixStillMatchesTheConstituent() {
        val rig = rig()
        rig.setAll(listOf(SAMSUNG))
        rig.stock(SAMSUNG)
        rig.judge("jA", symbol = Symbol("A005930"))
        rig.cycle.run()
        assertEquals(listOf(SAMSUNG), rig.entries.map { it.symbol })
    }

    @Test
    fun watchlistScopeStillWorksAndReportsItsOwnScope() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        val report = rig.cycle.run()
        assertEquals(listOf("SENT"), report.intents.map { it.outcome })
        assertEquals("WATCHLIST", assertNotNull(report.selection).scope)
    }

    @Test
    fun haltWritesAFreshNotEvaluatedStatusInsteadOfTheOldSelection() {
        val rig = rig()
        rig.setAll(listOf(SAMSUNG))
        rig.stock(SAMSUNG)
        rig.judge()
        val first = assertNotNull(rig.cycle.run().selection)
        assertEquals(1, first.entered)
        rig.killed = true
        rig.clock.now = rig.clock.now.plusSeconds(10)
        val halted = assertNotNull(rig.cycle.run().selection)
        assertNotNull(halted.notEvaluated)
        assertEquals(0, halted.qualified)
        assertTrue(halted.candidates.isEmpty())
        assertEquals(
            halted,
            rig.store.status
                .find()!!
                .selection,
            "the stored selection is the fresh one, not the old one",
        )
        assertEquals(rig.clock.now, halted.at)
    }

    @Test
    fun aFailedEvaluationAlsoWritesANotEvaluatedStatus() {
        val rig = rig()
        rig.setAll(listOf(SAMSUNG))
        val broken =
            RunTradingCycle(
                rig.rules,
                rig.broker,
                rig.gateway,
                rig.fills,
                {
                    com.traid.trading.command.domain.entity
                        .KillSwitchState(com.traid.trading.command.domain.vo.KillLevel.NONE)
                },
                rig.quotes,
                rig.judgmentSource,
                { emptyList() },
                rig.calendar,
                rig.store.orders,
                rig.store.positions,
                rig.portfolios,
                rig.store.status,
                rig.clock,
                EntryGate.OPEN,
                rig.fxSettler,
                membership = { rig.members },
                onCandidates = { error("tracker down") },
            )
        val sel = assertNotNull(broken.run().selection)
        assertTrue(sel.notEvaluated!!.contains("failed"))
    }
}
