package com.traid.market.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.domain.entity.IndexConstituent
import com.traid.market.command.domain.repository.IndexConstituentRepository
import com.traid.market.command.domain.vo.HeatmapIndex
import com.traid.market.command.domain.vo.IndexConstituents
import com.traid.market.query.ConstituentSetView
import com.traid.market.query.ConstituentView
import com.traid.market.query.IndexConstituentQuery
import com.traid.market.query.IndexMemberView
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate

data class IndexConstituentKey(
    var indexId: String = "",
    var symbol: String = "",
) : Serializable

@Entity
@Table(name = "index_constituent")
@IdClass(IndexConstituentKey::class)
class IndexConstituentEntity(
    @Id
    @Column(name = "index_id")
    var indexId: String,
    @Id
    var symbol: String,
    var name: String,
    var sector: String,
    var weight: Double?,
)

@Entity
@Table(name = "index_constituent_set")
class IndexConstituentSetEntity(
    @Id
    @Column(name = "index_id")
    var indexId: String,
    var source: String,
    @Column(name = "as_of")
    var asOf: LocalDate?,
    @Column(name = "refreshed_at")
    var refreshedAt: Instant,
)

interface IndexConstituentJpaRepository : JpaRepository<IndexConstituentEntity, IndexConstituentKey> {
    @Modifying
    @Query("delete from IndexConstituentEntity e where e.indexId = :indexId")
    fun deleteByIndexId(indexId: String): Int

    fun findByIndexId(indexId: String): List<IndexConstituentEntity>

    fun countByIndexId(indexId: String): Long
}

interface IndexConstituentSetJpaRepository : JpaRepository<IndexConstituentSetEntity, String>

@Component
@Transactional
class IndexConstituentStore(
    private val items: IndexConstituentJpaRepository,
    private val sets: IndexConstituentSetJpaRepository,
) : IndexConstituentRepository,
    IndexConstituentQuery {
    override fun replace(constituents: IndexConstituents) {
        val id = constituents.index.name
        items.deleteByIndexId(id)
        items.flush()
        items.saveAll(constituents.items.map { it.toEntity(id) })
        sets.save(IndexConstituentSetEntity(id, constituents.source, constituents.asOf, constituents.refreshedAt))
    }

    @Transactional(readOnly = true)
    override fun count(index: HeatmapIndex): Int = items.countByIndexId(index.name).toInt()

    @Transactional(readOnly = true)
    override fun find(index: String): ConstituentSetView? {
        val idx = HeatmapIndex.fromSlug(index) ?: return null
        val set = sets.findById(idx.name).orElse(null)
        val rows =
            items.findByIndexId(idx.name).mapNotNull { e ->
                e.weight?.let { w -> runCatching { ConstituentView(Symbol(e.symbol), e.name, e.sector, w) }.getOrNull() }
            }
        return ConstituentSetView(
            idx.slug,
            idx.label,
            idx.market,
            set?.source ?: "",
            set?.asOf,
            set?.refreshedAt ?: Instant.EPOCH,
            rows,
        )
    }

    @Transactional(readOnly = true)
    override fun tradableMembers(): List<IndexMemberView> =
        TRADABLE.flatMap { (id, market) ->
            if (!sets.existsById(id)) {
                emptyList()
            } else {
                items.findByIndexId(id).mapNotNull { e ->
                    runCatching { IndexMemberView(id, market, Symbol(e.symbol), e.name) }.getOrNull()
                }
            }
        }

    private fun IndexConstituent.toEntity(indexId: String) = IndexConstituentEntity(indexId, symbol.value, name, sector, weight)

    private companion object {
        /** `trading_index_member_v`와 같은 지수와 시장이어야 한다. */
        val TRADABLE = listOf("KOSPI200" to Market.KR, "SP500" to Market.US, "NASDAQ100" to Market.US)
    }
}
