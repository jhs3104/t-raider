package com.traid.account.infra.persistence

import com.traid.account.command.domain.entity.WatchlistItem
import com.traid.account.command.domain.repository.WatchlistRepository
import com.traid.common.Market
import com.traid.common.Symbol
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Entity
@Table(name = "watchlist_item")
class WatchlistEntity(
    @Id
    var symbol: String,
    var market: String,
    var name: String,
    @Column(name = "added_at")
    var addedAt: Instant,
)

interface WatchlistJpaRepository : JpaRepository<WatchlistEntity, String> {
    fun findAllByOrderByAddedAtAscSymbolAsc(): List<WatchlistEntity>
}

@Repository
@Transactional
class WatchlistRepositoryJpa(
    private val jpa: WatchlistJpaRepository,
) : WatchlistRepository {
    @Transactional(readOnly = true)
    override fun exists(symbol: Symbol) = jpa.existsById(symbol.value)

    override fun save(item: WatchlistItem) {
        jpa.save(WatchlistEntity(item.symbol.value, item.market.name, item.name, item.addedAt))
    }

    override fun delete(symbol: Symbol) {
        if (jpa.existsById(symbol.value)) jpa.deleteById(symbol.value)
    }

    @Transactional(readOnly = true)
    override fun findAll() =
        jpa.findAllByOrderByAddedAtAscSymbolAsc().map {
            WatchlistItem(Symbol(it.symbol), Market.valueOf(it.market), it.name, it.addedAt)
        }
}
