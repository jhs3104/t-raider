package com.traid.market.infra.persistence

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.domain.entity.ListedStock
import com.traid.market.command.domain.repository.ListedStockRepository
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.ListedStockSearch
import com.traid.market.query.ListedStockView
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Instant

@Entity
@Table(name = "listed_stock")
class ListedStockEntity(
    @Id
    var id: String,
    var market: String,
    var symbol: String,
    var name: String,
    var exchange: String? = null,
    @Column(name = "refreshed_at")
    var refreshedAt: Instant,
)

interface ListedStockJpaRepository : JpaRepository<ListedStockEntity, String> {
    @Modifying
    @Query("delete from ListedStockEntity e where e.market = :market")
    fun deleteByMarket(market: String): Int

    fun countByMarket(market: String): Long
}

/** 목록은 수천 줄이라 메모리에 들고 검색한다. 바꾸면 다음 조회 때 다시 읽는다. */
@Component
@Transactional
class ListedStockStore(
    private val jpa: ListedStockJpaRepository,
) : ListedStockRepository,
    ListedStockQuery {
    @Volatile
    private var cache: List<ListedStockView>? = null

    override fun replace(
        market: Market,
        stocks: List<ListedStock>,
        refreshedAt: Instant,
    ) {
        jpa.deleteByMarket(market.name)
        jpa.flush()
        jpa.saveAll(
            stocks.distinctBy { it.symbol }.map {
                ListedStockEntity(
                    "${market.name}:${it.symbol.value}",
                    market.name,
                    it.symbol.value,
                    it.name,
                    it.exchange?.name,
                    refreshedAt,
                )
            },
        )
        // 커밋 전에 비우면 다른 스레드가 옛 목록을 다시 읽어 하루 내내 들고 있을 수 있다. 커밋 뒤에 비운다.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                object : TransactionSynchronization {
                    override fun afterCommit() {
                        cache = null
                    }
                },
            )
        } else {
            cache = null
        }
    }

    @Transactional(readOnly = true)
    override fun count(market: Market): Int = jpa.countByMarket(market.name).toInt()

    @Transactional(readOnly = true)
    override fun all(): List<ListedStockView> =
        cache ?: jpa
            .findAll()
            .mapNotNull { e ->
                val market = Market.entries.firstOrNull { it.name == e.market } ?: return@mapNotNull null
                runCatching {
                    ListedStockView(
                        Symbol(e.symbol),
                        e.name,
                        market,
                        Exchange.entries.firstOrNull { it.name == e.exchange },
                    )
                }.getOrNull()
            }.also { cache = it }

    @Transactional(readOnly = true)
    override fun search(
        text: String,
        limit: Int,
    ): List<ListedStockView> = ListedStockSearch.rank(all(), text, limit)
}
