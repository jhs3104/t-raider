package com.traid.news.infra

import com.traid.account.query.AccountQuery
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.application.CollectionTargetProvider
import com.traid.news.command.domain.CollectionTarget
import com.traid.news.command.domain.TargetPriority

/**
 * 수집 대상 = 보유 > 관심 > 지수 구성 종목 > 시장 키워드. 같은 종목이 여러 곳에 있으면 우선순위가 가장 높은 하나만 낸다.
 * 한국 종목은 종목명으로, 미국 종목은 티커로 검색한다.
 */
class AccountCollectionTargets(
    private val account: AccountQuery,
    private val keywords: List<String>,
) : CollectionTargetProvider {
    override fun targets(): List<CollectionTarget> {
        val bySymbol = LinkedHashMap<Symbol, CollectionTarget>()

        fun offer(
            symbol: Symbol,
            market: Market,
            name: String,
            priority: TargetPriority,
        ) {
            val query = if (market == Market.KR) name else symbol.value
            bySymbol.putIfAbsent(symbol, CollectionTarget(query, symbol, market, priority))
        }
        account.holdings().forEach { offer(it.symbol, it.market, it.name, TargetPriority.HOLDING) }
        account.watchlist().forEach { offer(it.symbol, it.market, it.name, TargetPriority.WATCHLIST) }
        account.universe().forEach { offer(it.symbol, it.market, it.name, TargetPriority.INDEX_MEMBER) }
        val keywordTargets =
            keywords.distinct().map { CollectionTarget(it, null, null, TargetPriority.MARKET_KEYWORD) }
        return bySymbol.values.toList() + keywordTargets
    }
}
