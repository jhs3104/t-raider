package com.traid.market.command.domain.entity

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol

/** ETF·ETN·리츠·스팩·수익증권·워런트는 넣지 않는다. name은 한투 마스터의 한글명이다(나스닥도). */
data class ListedStock(
    val symbol: Symbol,
    val name: String,
    val market: Market,
    val exchange: Exchange? = null,
) {
    init {
        require(exchange == null || exchange.market == market) { "Exchange $exchange is not in $market: $symbol" }
        require(name.isNotBlank()) { "ListedStock name is blank: $symbol" }
    }
}
