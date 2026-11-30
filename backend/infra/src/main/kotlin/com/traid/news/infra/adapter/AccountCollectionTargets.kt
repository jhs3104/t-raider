package com.traid.news.infra.adapter

import com.traid.account.query.AccountQuery
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.query.ListedStockQuery
import com.traid.news.command.application.CollectionTargetProvider
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.TargetPriority
import org.slf4j.LoggerFactory

class AccountCollectionTargets(
    private val account: AccountQuery,
    private val listed: ListedStockQuery,
) : CollectionTargetProvider {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun targets(): List<CollectionTarget> {
        val bySymbol = LinkedHashMap<Symbol, CollectionTarget>()
        val listedNames by lazy { listed.names() }

        fun offer(
            symbol: Symbol,
            market: Market,
            name: String,
            priority: TargetPriority,
        ) {
            if (symbol in bySymbol) return
            val query =
                if (market == Market.KR) {
                    name.trim().takeIf { it.isNotEmpty() && it != symbol.value } ?: listedNames[symbol]
                } else {
                    symbol.value
                }
            if (query == null) {
                log.debug("skipping KR target {} without a name", symbol.value)
                return
            }
            bySymbol[symbol] = CollectionTarget(query, symbol, market, priority)
        }
        account.holdings().forEach { offer(it.symbol, it.market, it.name, TargetPriority.HOLDING) }
        account.watchlist().forEach { offer(it.symbol, it.market, it.name, TargetPriority.WATCHLIST) }
        account.indexMembers().forEach { offer(it.symbol, it.market, it.name, TargetPriority.INDEX_MEMBER) }
        return bySymbol.values.toList()
    }
}
