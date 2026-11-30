package com.traid.account.command.application

import com.traid.account.command.domain.entity.WatchlistItem
import com.traid.account.command.domain.repository.WatchlistRepository
import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Clock

class WatchlistUseCase(
    private val repository: WatchlistRepository,
    private val clock: Clock,
) {
    /** 이미 있는 종목이면 아무것도 바꾸지 않는다. */
    fun add(
        symbol: Symbol,
        market: Market,
        name: String,
    ) {
        if (repository.exists(symbol)) return
        repository.save(WatchlistItem(symbol, market, name, clock.instant()))
    }

    fun remove(symbol: Symbol) = repository.delete(symbol)

    fun list(): List<WatchlistItem> = repository.findAll()
}
