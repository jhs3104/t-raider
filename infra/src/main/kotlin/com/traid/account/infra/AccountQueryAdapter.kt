package com.traid.account.infra

import com.traid.account.command.application.HoldingsSource
import com.traid.account.command.application.WatchlistService
import com.traid.account.command.domain.Universe
import com.traid.account.query.AccountQuery
import com.traid.account.query.HoldingView
import com.traid.account.query.WatchlistView
import com.traid.common.Instrument
import com.traid.common.Symbol
import org.springframework.stereotype.Component

@Component
class AccountQueryAdapter(
    private val holdingsSource: HoldingsSource,
    private val watchlist: WatchlistService,
    private val universe: Universe,
) : AccountQuery {
    override fun holdings(): List<HoldingView> = holdingsSource.holdings()

    override fun watchlist() = watchlist.list().map { WatchlistView(it.symbol, it.market, it.name, it.addedAt) }

    override fun universe(): List<Instrument> = universe.members()

    override fun ownedSymbols(): Set<Symbol> = holdings().map { it.symbol }.toSet()
}
