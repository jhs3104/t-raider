package com.traid.market.command.application

import com.traid.common.Market
import com.traid.market.command.domain.entity.ListedStock
import com.traid.market.command.domain.repository.ListedStockRepository
import java.time.Clock

/** 상장 종목 목록을 내려받는 출처(한투 종목 마스터). */
fun interface ListedStockSource {
    fun fetch(market: Market): List<ListedStock>
}

data class ListedStockRefreshReport(
    val refreshed: Map<Market, Int>,
    val failed: Map<Market, String>,
)

/**
 * 코스피·나스닥 상장 종목 목록을 갱신한다. 시장마다 따로 하고, 한쪽이 실패하거나 목록이 비정상적으로 작으면
 * 그 시장의 기존 목록을 그대로 둔다(마스터 파일이 깨져서 목록이 사라지는 것을 막는다).
 */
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

    /** 목록이 빈 시장만 채운다. 앱을 처음 띄웠을 때 다음 아침까지 기다리지 않게 한다. */
    fun refreshEmpty(): ListedStockRefreshReport? {
        val empty = MARKETS.filter { repository.count(it) == 0 }
        return if (empty.isEmpty()) null else refresh(empty)
    }

    companion object {
        val MARKETS = listOf(Market.KR, Market.US)
        const val DEFAULT_MINIMUM_SIZE = 100
    }
}
