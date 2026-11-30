package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.RuleEvaluatorService
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.OrderKind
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

/** 지수 구성 종목 범위(ADR-0018 보강 5)에서 엔진이 후보를 스스로 고르는 순환. */
class IndexScopeCycleTest {
    private val hynix = Symbol("000660")
    private val naver = Symbol("035420")

    private fun rig(options: SelectionOptions = SelectionOptions()) =
        Rig(rules = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.INDEX_MEMBERS, selection = options)).also {
            it.watch.clear() // 관심 종목은 비어 있다. 이 범위에서는 쓰지 않는다.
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

    /** 20일 종가가 마지막만 105인 종목(진입 조건을 채운다)을 시세와 함께 준비한다. */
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
        rig.cycle.run() // 체결: 보유 종목과 보호 주문
        assertNotNull(rig.store.positions.find(SAMSUNG))
        // 삼성전자가 지수에서 빠지고(다른 종목만 남음) 가격이 손절 선까지 내려간다.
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
        // 보호 주문도 그대로다.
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
        assertNotNull(rig.store.positions.find(SAMSUNG))
        // 구성 종목을 15일 전에 받은 것이 되었다. 다른 종목의 호재 판정이 나온다.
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
        val report = rig.cycle.run() // 구성 종목이 비어 있다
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
        syms.forEachIndexed { i, s -> rig.judge("j$i", symbol = s, p = "0.${81 + i}") } // 000005가 가장 높다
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
        // 네이버는 이동평균 아래(내리막): 마지막 종가가 100보다 낮다.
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
        // 상태 저장소에도 같은 값이 남는다.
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
        // 한투 접두어 A가 붙은 코드로 판정이 와도 같은 종목이다(미국 BRK-B와 BRK.B는 도메인 시험에서 본다).
        val rig = rig()
        rig.setAll(listOf(SAMSUNG))
        rig.stock(SAMSUNG)
        rig.judge("jA", symbol = Symbol("A005930"))
        rig.cycle.run()
        assertEquals(listOf(SAMSUNG), rig.entries.map { it.symbol })
    }

    @Test
    fun watchlistScopeStillWorksAndReportsItsOwnScope() {
        val rig = Rig() // 기본 시험대는 관심 종목 범위다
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
        rig.killed = true // 전체 정지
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
