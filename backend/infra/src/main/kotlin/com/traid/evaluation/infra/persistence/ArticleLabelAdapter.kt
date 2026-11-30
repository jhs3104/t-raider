package com.traid.evaluation.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.evaluation.command.domain.entity.ArticleLabel
import com.traid.evaluation.command.domain.repository.ArticleLabelRepository
import com.traid.evaluation.command.domain.vo.LabelTarget
import com.traid.evaluation.command.domain.vo.LabelValue
import org.springframework.data.domain.PageRequest
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

private const val MARKET_WIDE = ""
private const val IN_CHUNK = 500

interface ArticleLabelJpaRepository : JpaRepository<ArticleLabelEntity, ArticleLabelKey> {
    @Query("select e from ArticleLabelEntity e where e.key.articleId in :ids")
    fun findByArticleIds(ids: Collection<UUID>): List<ArticleLabelEntity>

    @Query("select e from ArticleLabelEntity e order by e.labeledAt desc, e.key.articleId")
    fun findRecent(page: PageRequest): List<ArticleLabelEntity>

    @Query("select e.key.targetMarket, count(e) from ArticleLabelEntity e group by e.key.targetMarket")
    fun countByMarket(): List<Array<Any>>
}

@Repository
@Transactional
class ArticleLabelRepositoryJpa(
    private val jpa: ArticleLabelJpaRepository,
) : ArticleLabelRepository {
    override fun save(label: ArticleLabel) {
        jpa.save(label.toEntity())
    }

    @Transactional(readOnly = true)
    override fun find(
        articleId: UUID,
        target: LabelTarget,
    ): ArticleLabel? = jpa.findById(keyOf(articleId, target)).map { it.toDomain() }.orElse(null)

    override fun delete(
        articleId: UUID,
        target: LabelTarget,
    ): Boolean {
        val key = keyOf(articleId, target)
        if (!jpa.existsById(key)) return false
        jpa.deleteById(key)
        return true
    }

    @Transactional(readOnly = true)
    override fun recent(limit: Int): List<ArticleLabel> = jpa.findRecent(PageRequest.of(0, limit)).map { it.toDomain() }

    @Transactional(readOnly = true)
    override fun all(): List<ArticleLabel> = jpa.findAll().map { it.toDomain() }

    @Transactional(readOnly = true)
    override fun labeledPairs(articleIds: Collection<UUID>): Set<Pair<UUID, LabelTarget>> =
        articleIds
            .chunked(IN_CHUNK)
            .flatMap { jpa.findByArticleIds(it) }
            .mapTo(HashSet()) { it.key.articleId to it.key.targetOf() }

    @Transactional(readOnly = true)
    override fun countByMarket(): Map<Market, Int> =
        jpa.countByMarket().associate {
            Market.valueOf(it[0] as String) to
                (it[1] as Number).toInt()
        }
}

private fun keyOf(
    articleId: UUID,
    target: LabelTarget,
) = ArticleLabelKey(articleId, target.symbol?.value ?: MARKET_WIDE, target.market.name)

private fun ArticleLabelKey.targetOf() =
    LabelTarget(
        if (targetSymbol ==
            MARKET_WIDE
        ) {
            null
        } else {
            Symbol(targetSymbol)
        },
        Market.valueOf(targetMarket),
    )

private fun ArticleLabel.toEntity() = ArticleLabelEntity(keyOf(articleId, target), label.name, labeledAt, note, revision)

private fun ArticleLabelEntity.toDomain() =
    ArticleLabel(key.articleId, key.targetOf(), LabelValue.valueOf(label), labeledAt, note, revision)
