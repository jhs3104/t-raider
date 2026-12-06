package com.traid.trading.command.domain.service

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ADR-0037 6절: TEAM 장부의 매수 대상은 엔진과 같은 대상 종목이다. */
class CandidateSelectorScopeTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z")
    private val index = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.INDEX_MEMBERS)
    private val watch = index.copy(scope = TradingScope.WATCHLIST)

    private fun member(
        symbol: String,
        market: Market,
    ) = IndexMember(if (market == Market.KR) "KOSPI200" else "SP500", market, Symbol(symbol), "n$symbol", 1.0)

    private fun membership(refreshedAt: Instant = now.minus(Duration.ofDays(2))) =
        IndexMembership(
            listOf(
                IndexMemberSet("KOSPI200", Market.KR, refreshedAt, null, listOf(member("005930", Market.KR))),
                IndexMemberSet("SP500", Market.US, refreshedAt, null, listOf(member("BRK.B", Market.US))),
            ),
        )

    @Test
    fun indexScopeIsTheFreshIndexMembersOfThatMarket() {
        val scope = CandidateSelectorService.scope(index, membership(), emptyList(), now)
        assertTrue(scope(Market.KR, Symbol("005930")))
        assertTrue(scope(Market.US, Symbol("BRK.B")))
        assertFalse(scope(Market.KR, Symbol("000660")), "not a member")
        assertFalse(scope(Market.US, Symbol("005930")), "a member of another market")
        val watchlisted = listOf(Instrument(Symbol("000660"), Market.KR, "SK hynix"))
        assertFalse(CandidateSelectorService.scope(index, membership(), watchlisted, now)(Market.KR, Symbol("000660")))
    }

    @Test
    fun staleOrMissingMembershipPutsNothingInScope() {
        val stale = CandidateSelectorService.scope(index, membership(now.minus(Duration.ofDays(15))), emptyList(), now)
        assertFalse(stale(Market.KR, Symbol("005930")))
        val future = CandidateSelectorService.scope(index, membership(now.plusSeconds(60)), emptyList(), now)
        assertFalse(future(Market.KR, Symbol("005930")))
        assertFalse(CandidateSelectorService.scope(index, IndexMembership.EMPTY, emptyList(), now)(Market.KR, Symbol("005930")))
    }

    @Test
    fun watchlistScopeMatchesTheSameSymbolWrittenDifferently() {
        val listed = listOf(Instrument(Symbol("BRK-B"), Market.US, "Berkshire"), Instrument(Symbol("5930"), Market.KR, "Samsung"))
        val scope = CandidateSelectorService.scope(watch, membership(), listed, now)
        assertTrue(scope(Market.US, Symbol("BRK.B")))
        assertTrue(scope(Market.KR, Symbol("005930")))
        assertFalse(scope(Market.KR, Symbol("BRK.B")), "another market")
        assertFalse(scope(Market.KR, Symbol("000660")), "not listed")
        assertFalse(
            CandidateSelectorService.scope(watch, membership(), emptyList(), now)(Market.KR, Symbol("005930")),
            "index members do not count",
        )
    }
}
