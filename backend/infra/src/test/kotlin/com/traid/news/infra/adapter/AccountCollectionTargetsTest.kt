package com.traid.news.infra.adapter

import com.traid.account.query.AccountQuery
import com.traid.account.query.HoldingView
import com.traid.account.query.WatchlistView
import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.ListedStockView
import com.traid.news.command.domain.vo.TargetPriority
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals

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

        override fun indexMembers() = u

        override fun ownedSymbols() = h.map { it.symbol }.toSet()
    }

    private fun listed(vararg stocks: ListedStockView) =
        object : ListedStockQuery {
            override fun all() = stocks.toList()

            override fun search(
                text: String,
                limit: Int,
            ) = emptyList<ListedStockView>()
        }

    @Test
    fun krTargetWithoutNameUsesListedNameElseIsSkippedNeverBareCode() {
        val account =
            Fake(
                h = listOf(holding("000660", Market.KR, ""), holding("999999", Market.KR, "999999")),
                w = listOf(watch("005930", Market.KR, "  ")),
                u = listOf(Instrument(Symbol("NVDA"), Market.US, "")),
            )
        val targets =
            AccountCollectionTargets(
                account,
                listed(ListedStockView(Symbol("000660"), "SK하이닉스", Market.KR), ListedStockView(Symbol("005930"), "삼성전자", Market.KR)),
            ).targets()
        assertEquals(listOf("SK하이닉스", "삼성전자", "NVDA"), targets.map { it.query })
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
        val targets = AccountCollectionTargets(account, listed()).targets()
        val byQuery = targets.associateBy { it.query }
        assertEquals(4, targets.size)
        assertEquals(TargetPriority.HOLDING, byQuery["삼성전자"]!!.priority)
        assertEquals(TargetPriority.HOLDING, byQuery["NVDA"]!!.priority)
        assertEquals(Market.US, byQuery["NVDA"]!!.market)
        assertEquals(TargetPriority.WATCHLIST, byQuery["SK하이닉스"]!!.priority)
        assertEquals(TargetPriority.INDEX_MEMBER, byQuery["AAPL"]!!.priority)
        assertEquals(Symbol("AAPL"), byQuery["AAPL"]!!.symbol)
    }
}
