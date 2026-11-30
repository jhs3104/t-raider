package com.traid.market.api.controller

import com.traid.market.api.dto.StockSearchItemDto
import com.traid.market.query.ListedStockQuery
import com.traid.support.web.error.BadRequestException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 종목명·코드 검색. 예: /api/stocks?q=하이닉스 → SK하이닉스. 상장 종목(코스피·코스닥·나스닥 주식)만 찾는다. */
@RestController
class StockSearchController(
    private val stocks: ListedStockQuery,
) {
    @GetMapping("/api/stocks")
    fun search(
        @RequestParam q: String,
        @RequestParam(defaultValue = "10") limit: Int,
    ): List<StockSearchItemDto> {
        if (q.length > MAX_QUERY) throw BadRequestException("검색어가 너무 깁니다")
        return stocks
            .search(q, limit.coerceIn(1, MAX_LIMIT))
            .map { StockSearchItemDto(it.symbol.value, it.market.name, it.name, it.exchange?.name) }
    }

    private companion object {
        const val MAX_QUERY = 50
        const val MAX_LIMIT = 30
    }
}
