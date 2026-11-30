package com.traid.market.command.domain.repository

import com.traid.common.Market
import com.traid.market.command.domain.entity.ListedStock
import java.time.Instant

interface ListedStockRepository {
    fun replace(
        market: Market,
        stocks: List<ListedStock>,
        refreshedAt: Instant,
    )

    fun count(market: Market): Int
}
