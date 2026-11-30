package com.traid.market.command.application

import com.traid.common.Market
import com.traid.market.command.domain.entity.ListedStock
import com.traid.market.command.domain.repository.ListedStockRepository
import java.time.Clock

fun interface ListedStockSource {
    fun fetch(market: Market): List<ListedStock>
}

data class ListedStockRefreshReport(
    val refreshed: Map<Market, Int>,
    val failed: Map<Market, String>,
)

/** 목록이 비정상적으로 작으면 그 시장의 기존 목록을 그대로 둔다(마스터 파일이 깨져서 목록이 사라지는 것을 막는다). */
class RefreshListedStocksUseCase(
    private val source: ListedStockSource,
    private val repository: ListedStockRepository,
    private val clock: Clock,
    private val minimumSize: Int = DEFAULT_MINIMUM_SIZE,
) {
    fun refresh(markets: List<Market> = MARKETS): ListedStockRefreshReport {
        val refreshed = linkedMapOf<Market, Int>()
        val failed = linkedMapOf<Market, String>()
        for (market in markets) {
            try {
                val stocks = source.fetch(market)
                if (stocks.size < minimumSize) {
                    failed[market] = "too few stocks: ${stocks.size}"
                    continue
                }
                repository.replace(market, stocks, clock.instant())
                refreshed[market] = stocks.size
            } catch (e: Exception) {
                failed[market] = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
        return ListedStockRefreshReport(refreshed, failed)
    }

    fun refreshEmpty(): ListedStockRefreshReport? {
        val empty = MARKETS.filter { repository.count(it) == 0 }
        return if (empty.isEmpty()) null else refresh(empty)
    }

    companion object {
        val MARKETS = listOf(Market.KR, Market.US)
        const val DEFAULT_MINIMUM_SIZE = 100
    }
}
