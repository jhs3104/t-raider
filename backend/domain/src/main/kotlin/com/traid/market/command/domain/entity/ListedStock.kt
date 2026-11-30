package com.traid.market.command.domain.entity

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol

/**
 * 코스피·코스닥·나스닥·NYSE·AMEX에 상장된 주식 한 종목. ETF·ETN·리츠·스팩·수익증권·워런트는 넣지 않는다. 뉴스 제목에서 종목을 찾는 기준 목록이다.
 * name은 한글 종목명(나스닥도 한투 마스터의 한글명, 예: 엔비디아)이다.
 */
data class ListedStock(
    val symbol: Symbol,
    val name: String,
    val market: Market,
    /** 상장 거래소. 거래소를 모르는 옛 기록은 null. */
    val exchange: Exchange? = null,
) {
    init {
        require(exchange == null || exchange.market == market) { "Exchange $exchange is not in $market: $symbol" }
        require(name.isNotBlank()) { "ListedStock name is blank: $symbol" }
    }
}
