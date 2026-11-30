package com.traid.account.command.domain.repository

import com.traid.account.command.domain.entity.WatchlistItem
import com.traid.common.Symbol

interface WatchlistRepository {
    fun exists(symbol: Symbol): Boolean

    fun save(item: WatchlistItem)

    fun delete(symbol: Symbol)

    fun findAll(): List<WatchlistItem>
}
