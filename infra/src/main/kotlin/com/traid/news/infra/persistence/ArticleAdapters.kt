package com.traid.news.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.Article
import com.traid.news.command.domain.ArticleRepository
import com.traid.news.command.domain.CollectionCursor
import com.traid.news.command.domain.CollectionGap
import com.traid.news.command.domain.CollectionStateRepository
import com.traid.news.command.domain.ExternalKey
import com.traid.news.command.domain.Language
import com.traid.news.command.domain.SourceType
import com.traid.news.command.domain.TargetPriority
import com.traid.news.infra.NewsFilters
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.CollectionGapView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceCollectionView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import com.traid.support.text.takeUtf16Safe
import jakarta.persistence.EntityManager
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

private const val KEY_CHUNK = 500
private const val TITLE_MAX = 500
private const val SUMMARY_MAX = 2000
private const val PUBLISHER_MAX = 200

@Repository
@Transactional
class ArticleRepositoryJpa(
    private val jpa: ArticleJpaRepository,
) : ArticleRepository {
    @Transactional(readOnly = true)
    override fun existingKeys(keys: Collection<ExternalKey>): Set<ExternalKey> =
        keys
            .map { it.value }
            .chunked(KEY_CHUNK)
            .flatMapTo(HashSet()) { jpa.findExistingKeys(it) }
            .mapTo(HashSet()) { ExternalKey(it) }

    override fun save(a: Article) {
        jpa.save(a.toEntity())
    }

    private fun Article.toEntity() =
        ArticleEntity(
            id = id,
            sourceType = sourceType.name,
            externalKey = externalKey.value,
            kind = kind.name,
            title = title.takeUtf16Safe(TITLE_MAX),
            summary = summary.takeUtf16Safe(SUMMARY_MAX),
            url = url,
            publisher = publisher?.takeUtf16Safe(PUBLISHER_MAX),
            publishedAt = publishedAt,
            collectedAt = collectedAt,
            market = market?.name,
            language = language.name,
            backfill = backfill,
            targetPriority = targetPriority.name,
            symbols = symbols.mapTo(mutableSetOf()) { it.value },
        )
}

@Repository
@Transactional
class CollectionStateRepositoryJpa(
    private val cursors: CollectionCursorJpaRepository,
    private val gaps: CollectionGapJpaRepository,
    private val state: OperationStateJpaRepository,
    private val clock: Clock,
) : CollectionStateRepository {
    @Transactional(readOnly = true)
    override fun cursor(s: SourceType): CollectionCursor? =
        cursors.findById(s.name).orElse(null)?.let { CollectionCursor(SourceType.valueOf(it.sourceType), it.lastCollectedUntil) }

    override fun saveCursor(c: CollectionCursor) {
        cursors.save(CollectionCursorEntity(c.sourceType.name, c.lastCollectedUntil))
    }

    override fun saveGap(g: CollectionGap) {
        gaps.save(
            CollectionGapEntity(
                id = UUID.randomUUID(),
                sourceType = g.sourceType.name,
                query = g.query?.takeUtf16Safe(500),
                fromAt = g.from,
                toAt = g.to,
                reason = g.reason,
                recordedAt = clock.instant(),
            ),
        )
    }

    override fun operationStartedAt(): Instant {
        val existing = state.findById(OPERATION_STARTED_AT).orElse(null)
        if (existing != null) return Instant.parse(existing.value)
        val now = clock.instant()
        state.save(OperationStateEntity(OPERATION_STARTED_AT, now.toString()))
        return now
    }

    private companion object {
        const val OPERATION_STARTED_AT = "operation_started_at"
    }
}

@Repository
@Transactional(readOnly = true)
class ArticleQueryJpa(
    private val jpa: ArticleJpaRepository,
    private val cursors: CollectionCursorJpaRepository,
    private val gaps: CollectionGapJpaRepository,
    private val em: EntityManager,
    private val filters: NewsFilters,
) : ArticleQuery {
    override fun recentCandidates(
        since: Instant,
        limit: Int,
    ): List<ArticleView> = jpa.findSince(since, PageRequest.of(0, limit)).filterNot { it.hidden() }.map { it.toView() }

    override fun byIds(ids: Collection<UUID>): List<ArticleView> =
        if (ids.isEmpty()) emptyList() else jpa.findAllById(ids).map { it.toView() }

    override fun recent(
        filter: ArticleFilter,
        page: Int,
        size: Int,
    ): List<ArticleView> {
        if (filter.symbols?.isEmpty() == true || filter.ids?.isEmpty() == true) return emptyList()
        val where = mutableListOf<String>()
        if (filter.market != null) where += "a.market = :market"
        if (filter.ids != null) where += "a.id in :ids"
        if (filter.symbols != null) {
            where += "a.id in (select b.id from ArticleEntity b join b.symbols s where s in :symbols)"
        }
        // 저장된 기사 중 연예·스포츠 호스트와 시장 키워드 연예 기사는 읽을 때 숨긴다. 행은 지우지 않는다.
        val patterns = filters.blockedUrlPatterns()
        patterns.indices.forEach { where += "lower(a.url) not like :h$it" }
        val terms = filters.entertainmentTerms
        if (terms.isNotEmpty()) {
            where += "not (a.targetPriority = 'MARKET_KEYWORD' and (" + terms.indices.joinToString(" or ") { "a.title like :t$it" } + "))"
        }
        val jpql =
            "select a from ArticleEntity a" +
                (if (where.isEmpty()) "" else " where " + where.joinToString(" and ")) +
                " order by a.publishedAt desc, a.id"
        val q = em.createQuery(jpql, ArticleEntity::class.java)
        patterns.forEachIndexed { i, p -> q.setParameter("h$i", p) }
        terms.forEachIndexed { i, t -> q.setParameter("t$i", "%$t%") }
        filter.market?.let { q.setParameter("market", it.name) }
        filter.ids?.let { q.setParameter("ids", it) }
        filter.symbols?.let { q.setParameter("symbols", it.map(Symbol::value)) }
        q.firstResult = page * size
        q.maxResults = size
        return q.resultList.map { it.toView() }
    }

    override fun collectionCursors(): List<SourceCollectionView> =
        cursors.findAll().map { SourceCollectionView(SourceTypeView.valueOf(it.sourceType), it.lastCollectedUntil) }

    override fun recentGaps(limit: Int): List<CollectionGapView> =
        gaps.findAllByOrderByRecordedAtDesc(PageRequest.of(0, limit)).map {
            CollectionGapView(SourceTypeView.valueOf(it.sourceType), it.query, it.fromAt, it.toAt, it.reason, it.recordedAt)
        }

    private fun ArticleEntity.hidden() =
        filters.isBlockedUrl(url) || (targetPriority == TargetPriority.MARKET_KEYWORD.name && filters.hasEntertainmentTerm(title))

    private fun ArticleEntity.toView() =
        ArticleView(
            id = id,
            title = title,
            summary = summary,
            url = url,
            sourceType = SourceTypeView.valueOf(SourceType.valueOf(sourceType).name),
            publisher = publisher,
            publishedAt = publishedAt,
            symbols = symbols.mapTo(linkedSetOf()) { Symbol(it) },
            market = market?.let { Market.valueOf(it) },
            language = LanguageView.valueOf(Language.valueOf(language).name),
            backfill = backfill,
            targetPriority = TargetPriorityView.valueOf(TargetPriority.valueOf(targetPriority).name),
        )
}
