package com.traid.account.command.domain.entity

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant

data class WatchlistItem(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val addedAt: Instant,
)
