package com.traid.market.command.domain

import com.traid.common.Market
import com.traid.common.Symbol

/**
 * 코스피·나스닥에 상장된 주식 한 종목. ETF·ETN·리츠·스팩·수익증권·워런트는 넣지 않는다. 뉴스 제목에서 종목을 찾는 기준 목록이다.
 * name은 한글 종목명(나스닥도 한투 마스터의 한글명, 예: 엔비디아)이다.
 */
data class ListedStock(
    val symbol: Symbol,
    val name: String,
    val market: Market,
) {
    init {
        require(name.isNotBlank()) { "ListedStock name is blank: $symbol" }
    }
}
