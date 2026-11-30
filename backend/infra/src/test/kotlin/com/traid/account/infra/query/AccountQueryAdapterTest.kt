package com.traid.account.infra.query

import com.traid.account.command.application.HoldingsSource
import com.traid.account.command.application.WatchlistService
import com.traid.account.command.domain.entity.WatchlistItem
import com.traid.account.command.domain.repository.IndexMembers
import com.traid.account.command.domain.repository.WatchlistRepository
import com.traid.account.query.HoldingView
import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.query.ConstituentSetView
import com.traid.market.query.IndexConstituentQuery
import com.traid.market.query.IndexMemberView
import org.junit.jupiter.api.Test
import java.time.Clock
import kotlin.test.assertEquals

/** 수집 대상 지수 구성 종목: CSV가 비어 있어도 DB의 코스피200·나스닥100이 들어가야 공시 수집 대상이 생긴다. */
class AccountQueryAdapterTest {
    private val noHoldings =
        object : HoldingsSource {
            override fun holdings(): List<HoldingView> = emptyList()
        }
    private val noWatchlist =
        WatchlistService(
            object : WatchlistRepository {
                override fun exists(symbol: Symbol) = false

                override fun save(item: WatchlistItem) = Unit

                override fun delete(symbol: Symbol) = Unit

                override fun findAll(): List<WatchlistItem> = emptyList()
            },
            Clock.systemUTC(),
        )

    private fun db(vararg members: IndexMemberView) =
        object : IndexConstituentQuery {
            override fun find(index: String): ConstituentSetView? = null

            override fun tradableMembers() = members.toList()
        }

    @Test
    fun emptyFileStillGivesKospi200AndNasdaq100FromTheDatabaseButNotSp500() {
        val a =
            AccountQueryAdapter(
                noHoldings,
                noWatchlist,
                IndexMembers { emptyList() },
                db(
                    IndexMemberView("KOSPI200", Market.KR, Symbol("005930"), "삼성전자"),
                    IndexMemberView("NASDAQ100", Market.US, Symbol("NVDA"), "NVIDIA"),
                    IndexMemberView("SP500", Market.US, Symbol("HUM"), "Humana"),
                    IndexMemberView("SP500", Market.US, Symbol("NVDA"), "NVIDIA"),
                ),
            )
        assertEquals(listOf("005930", "NVDA"), a.indexMembers().map { it.symbol.value })
    }

    @Test
    fun fileEntriesComeFirstAndDuplicatesAreDropped() {
        val a =
            AccountQueryAdapter(
                noHoldings,
                noWatchlist,
                IndexMembers { listOf(Instrument(Symbol("005930"), Market.KR, "삼성전자(파일)")) },
                db(IndexMemberView("KOSPI200", Market.KR, Symbol("005930"), "삼성전자")),
            )
        assertEquals(listOf("삼성전자(파일)"), a.indexMembers().map { it.name })
    }
}
