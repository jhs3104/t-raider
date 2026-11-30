package com.traid.account.infra.query

import com.traid.account.command.application.HoldingsSource
import com.traid.account.command.application.WatchlistUseCase
import com.traid.account.command.domain.repository.IndexMembers
import com.traid.account.query.AccountQuery
import com.traid.account.query.HoldingView
import com.traid.account.query.WatchlistView
import com.traid.common.Instrument
import com.traid.common.Symbol
import com.traid.market.query.IndexConstituentQuery
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class AccountQueryAdapter(
    private val holdingsSource: HoldingsSource,
    private val watchlist: WatchlistUseCase,
    private val indexMembers: IndexMembers,
    private val constituents: IndexConstituentQuery,
) : AccountQuery {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun holdings(): List<HoldingView> = holdingsSource.holdings()

    override fun watchlist() = watchlist.list().map { WatchlistView(it.symbol, it.market, it.name, it.addedAt) }

    /** S&P500은 넣지 않는다. SEC를 종목마다 불러야 한다. */
    override fun indexMembers(): List<Instrument> {
        val fromFile = indexMembers.members()
        val fromDb =
            runCatching { constituents.tradableMembers() }
                .onFailure { log.warn("index members from DB unavailable: {}", it.javaClass.simpleName) }
                .getOrDefault(emptyList())
                .filter { it.indexId in COLLECTED_INDEXES }
                .map { Instrument(it.symbol, it.market, it.name) }
        return (fromFile + fromDb).distinctBy { it.market to it.symbol }
    }

    override fun ownedSymbols(): Set<Symbol> = holdings().map { it.symbol }.toSet()

    private companion object {
        val COLLECTED_INDEXES = setOf("KOSPI200", "NASDAQ100")
    }
}
