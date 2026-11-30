package com.traid.account.infra.query

import com.traid.account.command.application.HoldingsSource
import com.traid.account.command.application.WatchlistUseCase
import com.traid.account.command.domain.repository.IndexMembers
import com.traid.account.query.AccountQuery
import com.traid.account.query.HoldingView
import com.traid.account.query.WatchlistView
import com.traid.common.Instrument
import com.traid.common.Symbol
import com.traid.market.query.IndexConstituentQuery
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class AccountQueryAdapter(
    private val holdingsSource: HoldingsSource,
    private val watchlist: WatchlistUseCase,
    private val indexMembers: IndexMembers,
    private val constituents: IndexConstituentQuery,
) : AccountQuery {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun holdings(): List<HoldingView> = holdingsSource.holdings()

    override fun watchlist() = watchlist.list().map { WatchlistView(it.symbol, it.market, it.name, it.addedAt) }

    /**
     * 수집 대상의 지수 구성 종목: 사용자가 채운 CSV가 먼저, 그다음 DB에 받아 둔 코스피200·나스닥100(시장 컨텍스트의 공개 조회).
     * CSV만 읽던 때는 CSV가 비어 있어 공시(DART·SEC) 수집 대상이 0개였다. S&P500은 SEC를 종목마다 부르므로 넣지 않는다.
     */
    override fun indexMembers(): List<Instrument> {
        val fromFile = indexMembers.members()
        val fromDb =
            runCatching { constituents.tradableMembers() }
                .onFailure { log.warn("index members from DB unavailable: {}", it.javaClass.simpleName) }
                .getOrDefault(emptyList())
                .filter { it.indexId in COLLECTED_INDEXES }
                .map { Instrument(it.symbol, it.market, it.name) }
        return (fromFile + fromDb).distinctBy { it.market to it.symbol }
    }

    override fun ownedSymbols(): Set<Symbol> = holdings().map { it.symbol }.toSet()

    private companion object {
        val COLLECTED_INDEXES = setOf("KOSPI200", "NASDAQ100")
    }
}
