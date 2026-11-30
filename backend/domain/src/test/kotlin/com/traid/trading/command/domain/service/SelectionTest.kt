package com.traid.trading.command.domain.service

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SelectionTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z") // 목 10:00 KST
    private val rules = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.INDEX_MEMBERS)

    private fun bd(s: String) = BigDecimal(s)

    private fun member(
        symbol: String,
        market: Market = Market.KR,
        weight: Double = 1.0,
    ) = IndexMember(if (market == Market.KR) "KOSPI200" else "SP500", market, Symbol(symbol), "n$symbol", weight)

    private fun membership(
        kr: List<IndexMember> = emptyList(),
        us: List<IndexMember> = emptyList(),
        krAt: Instant = now.minus(Duration.ofDays(2)),
        usAt: Instant = now.minus(Duration.ofDays(2)),
    ): IndexMembership {
        val sets = mutableListOf<IndexMemberSet>()
        if (kr.isNotEmpty()) sets += IndexMemberSet("KOSPI200", Market.KR, krAt, null, kr)
        if (us.isNotEmpty()) sets += IndexMemberSet("SP500", Market.US, usAt, null, us)
        return IndexMembership(sets)
    }

    private fun judgment(
        id: String,
        symbol: String,
        p: String = "0.9",
        market: Market = Market.KR,
        at: Instant = now.minusSeconds(300),
        direction: JudgmentDirection = JudgmentDirection.POSITIVE,
        withheld: Boolean = false,
        late: Boolean = false,
        backfill: Boolean = false,
        model: String = "jev",
    ) = JudgmentInput(id, Symbol(symbol), market, direction, bd(p), model, at, withheld, late, backfill, true)

    // --- 종목 코드 모양 ---

    @Test
    fun symbolFormsMeetInTheMiddle() {
        assertEquals("005930", Symbol.normalize(Market.KR, "5930")?.value)
        assertEquals("005930", Symbol.normalize(Market.KR, " 005930 ")?.value)
        assertEquals("005930", Symbol.normalize(Market.KR, "A005930")?.value) // 한투 접두어
        assertEquals("0000D0", Symbol.normalize(Market.KR, "0000d0")?.value) // 영숫자 신규 코드
        assertEquals("BRK.B", Symbol.normalize(Market.US, "BRK-B")?.value)
        assertEquals("BRK.B", Symbol.normalize(Market.US, "brk/b")?.value)
        assertEquals("BRK.B", Symbol.normalize(Market.US, "BRK.B")?.value)
        assertEquals("BF.B", Symbol.normalize(Market.US, "BF B")?.value)
        assertEquals("AAPL", Symbol.normalize(Market.US, "aapl")?.value)
        assertNull(Symbol.normalize(Market.US, ""))
        assertNull(Symbol.normalize(Market.US, "NOT A/VALID$"))
    }

    @Test
    fun aJudgmentWrittenAsBrkDashBMatchesTheConstituentBrkDotB() {
        val m = membership(us = listOf(member("BRK.B", Market.US), member("AAPL", Market.US)))
        val sel =
            CandidateSelectorService.select(
                rules,
                listOf(judgment("j1", "BRK-B", market = Market.US), judgment("j2", "aapl", market = Market.US)),
                m,
                now,
            )
        assertEquals(setOf("BRK.B", "AAPL"), sel.candidates.map { it.symbol.value }.toSet())
        // 후보 종목 코드는 구성 종목의 모양이고, 규칙에 넘기는 판정도 같은 모양이다.
        assertTrue(sel.judgments.any { it.symbol.value == "BRK.B" })
        assertFalse(sel.judgments.any { it.symbol.value == "BRK-B" })
    }

    @Test
    fun aShortKoreanCodeMatchesTheSixDigitConstituent() {
        val m = membership(kr = listOf(member("005930")))
        val sel = CandidateSelectorService.select(rules, listOf(judgment("j1", "5930")), m, now)
        assertEquals(listOf("005930"), sel.candidates.map { it.symbol.value })
    }

    // --- 후보 ---

    @Test
    fun aMemberIsKeptAndANonMemberIsDropped() {
        val m = membership(kr = listOf(member("005930")))
        val sel = CandidateSelectorService.select(rules, listOf(judgment("j1", "005930"), judgment("j2", "000660")), m, now)
        assertEquals(listOf("005930"), sel.candidates.map { it.symbol.value })
        assertEquals(2, sel.qualified)
        assertEquals(1, sel.passedMembership)
        assertEquals(mapOf(Rejection.NOT_INDEX_MEMBER to 1), sel.rejections)
    }

    @Test
    fun onlyEntryQualifyingJudgmentsMakeACandidate() {
        val m =
            membership(
                kr =
                    listOf(
                        member("000001"),
                        member("000002"),
                        member("000003"),
                        member("000004"),
                        member("000005"),
                        member("000006"),
                        member("000007"),
                    ),
            )
        val judgments =
            listOf(
                judgment("ok", "000001"),
                judgment("neg", "000002", direction = JudgmentDirection.NEGATIVE),
                judgment("neutral", "000003", direction = JudgmentDirection.NEUTRAL),
                judgment("low", "000004", p = "0.79"),
                judgment("withheld", "000005", withheld = true),
                judgment("late", "000006", late = true),
                judgment("backfill", "000007", backfill = true),
                judgment("other-model", "000007", model = "kev"),
                judgment("old", "000007", at = now.minus(Duration.ofMinutes(31))),
            )
        val sel = CandidateSelectorService.select(rules, judgments, m, now)
        assertEquals(listOf("000001"), sel.candidates.map { it.symbol.value })
        assertEquals(1, sel.qualified)
    }

    @Test
    fun theCapKeepsTheHighestProbabilitiesAndBreaksTiesByTheNewestJudgment() {
        val small = rules.copy(selection = SelectionOptions(maxCandidates = 3))
        val syms = (1..6).map { "00000$it" }
        val m = membership(kr = syms.map { member(it) })
        val judgments =
            listOf(
                judgment("a", "000001", p = "0.85"),
                judgment("b", "000002", p = "0.95"),
                judgment("c", "000003", p = "0.90", at = now.minusSeconds(600)),
                judgment("d", "000004", p = "0.90", at = now.minusSeconds(60)), // c와 같은 확률, 더 최신
                judgment("e", "000005", p = "0.81"),
                judgment("f", "000006", p = "0.88"),
            )
        val sel = CandidateSelectorService.select(small, judgments, m, now)
        assertEquals(listOf("000002", "000004", "000003"), sel.candidates.map { it.symbol.value })
        assertEquals(6, sel.qualified)
        assertEquals(6, sel.passedMembership)
        assertEquals(mapOf(Rejection.OVER_CAP to 3), sel.rejections)
    }

    @Test
    fun theBestJudgmentPerSymbolDecidesItsRank() {
        val small = rules.copy(selection = SelectionOptions(maxCandidates = 1))
        val m = membership(kr = listOf(member("000001"), member("000002")))
        val judgments =
            listOf(
                judgment("a1", "000001", p = "0.82"),
                judgment("a2", "000001", p = "0.99"),
                judgment("b1", "000002", p = "0.95"),
            )
        val sel = CandidateSelectorService.select(small, judgments, m, now)
        assertEquals(listOf("000001"), sel.candidates.map { it.symbol.value })
        assertEquals("a2", sel.candidates.single().judgmentId)
        assertEquals(2, sel.qualified) // 종목 수다. 판정 수가 아니다.
    }

    @Test
    fun aClosedMarketDoesNotTakeUpACandidateSlot() {
        val small = rules.copy(selection = SelectionOptions(maxCandidates = 1))
        val m = membership(kr = listOf(member("005930")), us = listOf(member("AAPL", Market.US)))
        val judgments = listOf(judgment("us", "AAPL", p = "0.99", market = Market.US), judgment("kr", "005930", p = "0.85"))
        val sel = CandidateSelectorService.select(small, judgments, m, now, open = setOf(Market.KR))
        assertEquals(listOf("005930"), sel.candidates.map { it.symbol.value })
        assertEquals(mapOf(Rejection.MARKET_CLOSED to 1), sel.rejections)
    }

    // --- 구성 종목 신선도 ---

    @Test
    fun missingMembershipDisablesThatMarketOnly() {
        val m = membership(us = listOf(member("AAPL", Market.US)))
        val sel =
            CandidateSelectorService.select(
                rules,
                listOf(judgment("kr", "005930"), judgment("us", "AAPL", market = Market.US)),
                m,
                now,
            )
        assertEquals(listOf("AAPL"), sel.candidates.map { it.symbol.value })
        assertEquals(mapOf(Rejection.MEMBERSHIP_UNUSABLE to 1), sel.rejections)
        val kr = sel.markets.single { it.market == Market.KR }
        assertFalse(kr.usable)
        assertNotNull(kr.reason)
        assertTrue(sel.markets.single { it.market == Market.US }.usable)
    }

    @Test
    fun staleMembershipDisablesEntriesAndTheLimitIsTheConfiguredAge() {
        val m = membership(kr = listOf(member("005930")), krAt = now.minus(Duration.ofDays(15)))
        val stale = CandidateSelectorService.select(rules, listOf(judgment("j", "005930")), m, now)
        assertTrue(stale.candidates.isEmpty())
        assertFalse(stale.markets.single { it.market == Market.KR }.usable)
        assertTrue(
            stale.markets
                .single { it.market == Market.KR }
                .reason!!
                .contains("older"),
        )

        val atLimit = membership(kr = listOf(member("005930")), krAt = now.minus(Duration.ofDays(14)))
        assertEquals(1, CandidateSelectorService.select(rules, listOf(judgment("j", "005930")), atLimit, now).candidates.size)

        val strict = rules.copy(selection = SelectionOptions(membershipMaxAge = Duration.ofDays(1)))
        assertTrue(CandidateSelectorService.select(strict, listOf(judgment("j", "005930")), atLimit, now).candidates.isEmpty())
    }

    @Test
    fun readingNothingMeansNoEntries() {
        val sel = CandidateSelectorService.select(rules, listOf(judgment("j", "005930")), IndexMembership.EMPTY, now)
        assertTrue(sel.candidates.isEmpty())
        assertEquals(mapOf(Rejection.MEMBERSHIP_UNUSABLE to 1), sel.rejections)
    }

    // --- 가격만 쓰는 백테스트 ---

    @Test
    fun priceOnlySelectionTakesTheLargestMembersByWeightPerMarket() {
        val kr = (1..5).map { member("00000$it", weight = it.toDouble()) }
        val us = (1..5).map { member("US$it", Market.US, weight = it * 2.0) }
        val sel = CandidateSelectorService.selectByWeight(rules, membership(kr = kr, us = us), now, limit = 4)
        // 시장마다 4 / 2 = 2개씩, 비중이 큰 순.
        assertEquals(setOf("000005", "000004", "US5", "US4"), sel.candidates.map { it.symbol.value }.toSet())
        assertTrue(sel.judgments.isEmpty())
    }

    @Test
    fun priceOnlySelectionHonoursTheDefaultOfThirtyAndSkipsUnusableMarkets() {
        val kr = (1..40).map { member("%06d".format(it), weight = it.toDouble()) }
        val sel =
            CandidateSelectorService.selectByWeight(
                rules,
                membership(kr = kr, us = listOf(member("AAPL", Market.US)), usAt = now.minus(Duration.ofDays(30))),
                now,
            )
        assertEquals(30, sel.candidates.size)
        assertEquals(
            "000040",
            sel.candidates
                .first()
                .symbol.value,
        )
        assertTrue(sel.candidates.all { it.market == Market.KR })
    }

    @Test
    fun priceOnlySelectionTakesAtMostOneHundredPerMarketUpToTwoHundred() {
        val kr = (1..150).map { member("%06d".format(it), weight = it.toDouble()) }
        val us = (1..150).map { member("US%03d".format(it), Market.US, weight = it.toDouble()) }
        val wide = rules.copy(selection = SelectionOptions(backtestMembers = 200))
        val both = CandidateSelectorService.selectByWeight(wide, membership(kr = kr, us = us), now)
        assertEquals(200, both.candidates.size)
        assertEquals(100, both.candidates.count { it.market == Market.KR })
        assertEquals(100, both.candidates.count { it.market == Market.US })
        // 시장 하나만 쓸 수 있어도 그 시장에서 100개를 넘기지 않는다.
        val one = CandidateSelectorService.selectByWeight(wide, membership(kr = kr), now)
        assertEquals(100, one.candidates.size)
    }

    // --- 관심 종목 범위 ---

    @Test
    fun watchlistScopeUsesTheWatchlistAndNoCap() {
        val list = listOf(Instrument(Symbol("005930"), Market.KR, "삼성전자"), Instrument(Symbol("000660"), Market.KR, "SK하이닉스"))
        val sel =
            CandidateSelectorService.selectWatchlist(
                rules.copy(scope = TradingScope.WATCHLIST),
                listOf(judgment("a", "005930"), judgment("b", "035420")),
                list,
                now,
            )
        assertEquals(listOf("000660", "005930"), sel.candidates.map { it.symbol.value })
        assertEquals(2, sel.qualified)
        assertEquals(1, sel.passedMembership)
    }

    @Test
    fun theSelectionOptionsRejectNonsense() {
        assertTrue(runCatching { SelectionOptions(maxCandidates = 0) }.isFailure)
        assertTrue(runCatching { SelectionOptions(maxCandidates = 51) }.isFailure)
        assertTrue(runCatching { SelectionOptions(backtestMembers = 201) }.isFailure)
        assertTrue(runCatching { SelectionOptions(membershipMaxAge = Duration.ZERO) }.isFailure)
    }

    @Test
    fun parseAnyFindsTheMarketAndTheForm() {
        assertEquals(Market.KR to Symbol("005930"), Symbol.parseAny("5930"))
        assertEquals(Market.KR to Symbol("005930"), Symbol.parseAny("A005930"))
        assertEquals(Market.US to Symbol("BRK.B"), Symbol.parseAny("brk-b"))
        assertEquals(Market.US to Symbol("AAPL"), Symbol.parseAny(" aapl "))
        assertNull(Symbol.parseAny("not a symbol!"))
        assertNull(Symbol.parseAny(""))
    }

    @Test
    fun aFutureRefreshTimeIsNotUsable() {
        val m = membership(kr = listOf(member("005930")), krAt = now.plusSeconds(60))
        val a = m.assess(Market.KR, now, Duration.ofDays(14))
        assertFalse(a.usable)
        assertTrue(a.reason!!.contains("future"))
        assertTrue(CandidateSelectorService.select(rules, listOf(judgment("j", "005930")), m, now).candidates.isEmpty())
    }

    @Test
    fun aStaleSetDoesNotBlockTheFreshOneInTheSameMarket() {
        val sets =
            listOf(
                IndexMemberSet("SP500", Market.US, now.minus(Duration.ofDays(2)), null, listOf(member("AAPL", Market.US))),
                IndexMemberSet("NASDAQ100", Market.US, now.minus(Duration.ofDays(30)), null, listOf(member("NVDA", Market.US))),
            )
        val m = IndexMembership(sets)
        val a = m.assess(Market.US, now, Duration.ofDays(14))
        assertTrue(a.usable)
        assertTrue(a.reason!!.contains("NASDAQ100"))
        val sel =
            CandidateSelectorService.select(
                rules,
                listOf(judgment("a", "AAPL", market = Market.US), judgment("n", "NVDA", market = Market.US)),
                m,
                now,
            )
        assertEquals(listOf("AAPL"), sel.candidates.map { it.symbol.value })
        assertEquals(mapOf(Rejection.NOT_INDEX_MEMBER to 1), sel.rejections)
    }

    @Test
    fun theUsMembersAreTheUnionOfSp500AndNasdaq100() {
        val sets =
            listOf(
                IndexMemberSet(
                    "SP500",
                    Market.US,
                    now.minus(Duration.ofDays(2)),
                    null,
                    listOf(member("AAPL", Market.US), member("MSFT", Market.US)),
                ),
                IndexMemberSet(
                    "NASDAQ100",
                    Market.US,
                    now.minus(Duration.ofDays(1)),
                    null,
                    listOf(member("MSFT", Market.US), member("PDD", Market.US)),
                ),
            )
        val sel =
            CandidateSelectorService.select(
                rules,
                listOf("AAPL", "MSFT", "PDD").mapIndexed { i, s -> judgment("j$i", s, market = Market.US) },
                IndexMembership(sets),
                now,
            )
        assertEquals(setOf("AAPL", "MSFT", "PDD"), sel.candidates.map { it.symbol.value }.toSet())
        assertEquals(3, sel.markets.single { it.market == Market.US }.memberCount)
    }

    @Test
    fun theBacktestTargetPredicateIsTheEntryPredicate() {
        val j = judgment("a", "000001")
        assertTrue(RuleEvaluatorService.entryQualifying(rules, j))
        assertFalse(RuleEvaluatorService.entryQualifying(rules, judgment("b", "000001", model = "kev")))
        assertFalse(RuleEvaluatorService.entryQualifying(rules, judgment("c", "000001", p = "0.5")))
        assertEquals(
            listOf("a"),
            CandidateSelectorService
                .qualifiedAnyTime(rules, listOf(j, judgment("b", "000002", late = true), judgment("x", "000003", model = "kev")))
                .map { it.id },
        )
    }

    @Test
    fun anOverlappingUsSymbolKeepsTheWeightedSp500RowInEitherSetOrder() {
        fun us(
            index: String,
            vararg rows: Pair<String, Double?>,
        ) = IndexMemberSet(
            index,
            Market.US,
            now.minus(Duration.ofDays(1)),
            null,
            rows.map { (s, w) ->
                IndexMember(index, Market.US, Symbol(s), "$index-$s", w)
            },
        )
        val sp = us("SP500", "AAPL" to 6.5, "MSFT" to 6.0)
        val nq = us("NASDAQ100", "AAPL" to null, "PDD" to null)
        for (order in listOf(listOf(sp, nq), listOf(nq, sp))) {
            val m = IndexMembership(order)
            val aapl = m.member(Market.US, Symbol("AAPL"))!!
            assertEquals("SP500", aapl.indexId)
            assertEquals(6.5, aapl.weight)
            assertEquals("SP500-AAPL", aapl.name)
            val sel = CandidateSelectorService.selectByWeight(rules, m, now, limit = 30)
            assertEquals(listOf("AAPL", "MSFT", "PDD"), sel.candidates.map { it.symbol.value }) // 비중 없는 종목은 뒤
        }
        // 비중이 둘 다 없으면 지수 ID 순이다.
        val a = IndexMembership(listOf(us("NASDAQ100", "X" to null), us("DOW30", "X" to null)))
        assertEquals("DOW30", a.member(Market.US, Symbol("X"))!!.indexId)
    }
}
