package com.traid.news.infra

import com.traid.account.query.AccountQuery
import com.traid.account.query.HoldingView
import com.traid.account.query.WatchlistView
import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.TargetPriority
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AccountCollectionTargetsTest {
    private val one = BigDecimal.ONE

    private fun holding(
        s: String,
        m: Market,
        n: String,
    ) = HoldingView(Symbol(s), m, n, one, one, one, BigDecimal.ZERO)

    private fun watch(
        s: String,
        m: Market,
        n: String,
    ) = WatchlistView(Symbol(s), m, n, Instant.EPOCH)

    private class Fake(
        val h: List<HoldingView>,
        val w: List<WatchlistView>,
        val u: List<Instrument>,
    ) : AccountQuery {
        override fun holdings() = h

        override fun watchlist() = w

        override fun universe() = u

        override fun ownedSymbols() = h.map { it.symbol }.toSet()
    }

    @Test
    fun targetsDeduplicateBySymbolKeepingHighestPriority() {
        val account =
            Fake(
                h = listOf(holding("005930", Market.KR, "삼성전자"), holding("NVDA", Market.US, "NVIDIA")),
                w = listOf(watch("005930", Market.KR, "삼성전자"), watch("000660", Market.KR, "SK하이닉스")),
                u =
                    listOf(
                        Instrument(Symbol("000660"), Market.KR, "SK하이닉스"),
                        Instrument(Symbol("NVDA"), Market.US, "NVIDIA"),
                        Instrument(Symbol("AAPL"), Market.US, "Apple"),
                    ),
            )
        val targets = AccountCollectionTargets(account, emptyList()).targets()
        val byQuery = targets.associateBy { it.query }
        assertEquals(4, targets.size)
        assertEquals(TargetPriority.HOLDING, byQuery["삼성전자"]!!.priority)
        assertEquals(TargetPriority.HOLDING, byQuery["NVDA"]!!.priority)
        assertEquals(Market.US, byQuery["NVDA"]!!.market)
        assertEquals(TargetPriority.WATCHLIST, byQuery["SK하이닉스"]!!.priority)
        assertEquals(TargetPriority.INDEX_MEMBER, byQuery["AAPL"]!!.priority)
        assertEquals(Symbol("AAPL"), byQuery["AAPL"]!!.symbol)
    }

    @Test
    fun marketKeywordsBecomeKeywordTargets() {
        val keywords = MarketKeywords.load()
        assertEquals(listOf("금리", "환율", "유가", "관세", "전쟁", "연준", "한국은행"), keywords)
        val targets = AccountCollectionTargets(Fake(emptyList(), emptyList(), emptyList()), keywords).targets()
        assertEquals(keywords, targets.map { it.query })
        assertEquals(setOf(TargetPriority.MARKET_KEYWORD), targets.map { it.priority }.toSet())
        assertNull(targets[0].symbol)
        assertNull(targets[0].market)
    }
}
