package com.traid.market.command.domain

import com.traid.common.Market
import java.time.Instant

interface ListedStockRepository {
    /** 그 시장의 상장 종목 목록을 통째로 바꾼다. */
    fun replace(
        market: Market,
        stocks: List<ListedStock>,
        refreshedAt: Instant,
    )

    fun count(market: Market): Int
}
