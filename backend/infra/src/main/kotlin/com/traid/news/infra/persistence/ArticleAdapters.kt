package com.traid.news.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.entity.ArticleAlias
import com.traid.news.command.domain.entity.CollectionCursor
import com.traid.news.command.domain.entity.CollectionGap
import com.traid.news.command.domain.repository.ArticleRepository
import com.traid.news.command.domain.repository.CollectionStateRepository
import com.traid.news.command.domain.repository.StoredSameArticle
import com.traid.news.command.domain.service.SameArticle
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SameArticleKey
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import com.traid.news.infra.file.NewsRelevance
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleSourceView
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
import java.time.temporal.ChronoUnit
import java.util.UUID

private const val KEY_CHUNK = 500
private const val RELEVANCE_BATCH = 200
private const val RANGE_CHUNK = 100
private const val TITLE_MAX = 500
private const val SUMMARY_MAX = 2000
private const val PUBLISHER_MAX = 200

@Repository
@Transactional
class ArticleRepositoryJpa(
    private val jpa: ArticleJpaRepository,
    private val aliases: ArticleAliasJpaRepository,
    private val em: EntityManager,
) : ArticleRepository {
    @Transactional(readOnly = true)
    override fun existingKeys(keys: Collection<ExternalKey>): Set<ExternalKey> =
        keys
            .map { it.value }
            .distinct()
            .chunked(KEY_CHUNK)
            .flatMapTo(HashSet()) { jpa.findExistingKeys(it) + aliases.findExistingKeys(it) }
            .mapTo(HashSet()) { ExternalKey(it) }

    override fun save(
        a: Article,
        aliases: List<ArticleAlias>,
    ): Int {
        require(aliases.all { it.articleId == a.id }) { "aliases must belong to the saved article" }
        jpa.save(a.toEntity())
        return insertAliases(aliases)
    }

    override fun attachAliases(
        articleId: UUID,
        aliases: List<ArticleAlias>,
    ): Int {
        require(aliases.all { it.articleId == articleId }) { "aliases must belong to the article they are attached to" }
        return insertAliases(aliases)
    }

    /**
     * 다른 출처는 넣기만 한다(persist, 덮어쓰지 않는다). 같은 트랜잭션에서 키가 이미 있는지(기사 줄·다른 출처) 먼저 보고
     * 있는 것은 건너뛴다. 그래서 키 충돌로 트랜잭션이 깨져 기사까지 되돌려지는 일이 없다. 수집기는 하나만 돈다.
     */
    private fun insertAliases(list: List<ArticleAlias>): Int {
        val fresh = list.distinctBy { it.externalKey }
        if (fresh.isEmpty()) return 0
        val taken =
            fresh
                .map { it.externalKey.value }
                .chunked(KEY_CHUNK)
                .flatMapTo(HashSet()) { aliases.findExistingKeys(it) + jpa.findExistingKeys(it) }
        var added = 0
        for (alias in fresh) {
            if (alias.externalKey.value in taken) continue
            em.persist(
                ArticleAliasEntity(
                    externalKey = alias.externalKey.value,
                    articleId = alias.articleId,
                    sourceType = alias.sourceType.name,
                    url = alias.url,
                    collectedAt = alias.collectedAt,
                ),
            )
            added++
        }
        return added
    }

    /** 시장이 같고 발행 시각이 키의 초 안([t, t+1s))에 드는 뉴스를 읽어, 정규화한 제목까지 키가 맞는 줄만 돌려준다. */
    @Transactional(readOnly = true)
    override fun findSameArticleCandidates(keys: Collection<SameArticleKey>): List<StoredSameArticle> {
        val wanted = keys.toSet()
        val out = mutableListOf<StoredSameArticle>()
        for ((market, group) in wanted.groupBy { it.market }) {
            for (seconds in group.map { it.publishedAt.truncatedTo(ChronoUnit.SECONDS) }.distinct().chunked(RANGE_CHUNK)) {
                val ranges = seconds.indices.joinToString(" or ") { "(a.publishedAt >= :from$it and a.publishedAt < :to$it)" }
                // 예전 네이버 기사는 읽을 때 숨기므로 붙일 대상에서 뺀다.
                val jpql =
                    "select a.id, a.title, a.publishedAt, a.collectedAt from ArticleEntity a " +
                        "where a.kind = :kind and a.sourceType <> :hidden and " +
                        (if (market == null) "a.market is null" else "a.market = :market") +
                        " and ($ranges)"
                val q = em.createQuery(jpql, Array<Any>::class.java)
                q.setParameter("kind", ArticleKind.NEWS.name)
                q.setParameter("hidden", SourceType.NAVER_NEWS.name)
                market?.let { q.setParameter("market", it.name) }
                seconds.forEachIndexed { i, t ->
                    q.setParameter("from$i", t)
                    q.setParameter("to$i", t.plusSeconds(1))
                }
                for (row in q.resultList) {
                    val key = SameArticle.keyOf(ArticleKind.NEWS, market, row[1] as String, row[2] as Instant) ?: continue
                    if (key in wanted) out += StoredSameArticle(row[0] as UUID, key, row[3] as Instant)
                }
            }
        }
        return out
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
    private val aliases: ArticleAliasJpaRepository,
    private val cursors: CollectionCursorJpaRepository,
    private val gaps: CollectionGapJpaRepository,
    private val em: EntityManager,
    private val relevance: NewsRelevance = NewsRelevance.default(),
) : ArticleQuery {
    override fun recentCandidates(
        since: Instant,
        limit: Int,
    ): List<ArticleView> = jpa.findSince(since, PageRequest.of(0, limit)).map { it.toView() }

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
        if (filter.publishedFrom != null) where += "a.publishedAt >= :publishedFrom"
        if (filter.symbols != null) {
            where += "a.id in (select b.id from ArticleEntity b join b.symbols s where s in :symbols)"
        }
        // 예전에 저장된 네이버 기사는 읽을 때 숨긴다. 행은 지우지 않는다(판정이 참조한다).
        where += "a.sourceType <> '${SourceType.NAVER_NEWS.name}'"
        val jpql =
            "select a from ArticleEntity a" +
                (if (where.isEmpty()) "" else " where " + where.joinToString(" and ")) +
                " order by a.publishedAt desc, a.id"
        val q = em.createQuery(jpql, ArticleEntity::class.java)
        filter.market?.let { q.setParameter("market", it.name) }
        filter.ids?.let { q.setParameter("ids", it) }
        filter.publishedFrom?.let { q.setParameter("publishedFrom", it) }
        filter.symbols?.let { q.setParameter("symbols", it.map(Symbol::value)) }
        // 저장된 한투 국내 뉴스 중 시장과 무관한 제목은 메모리에서 거른다(행은 그대로). 쪽 위치가 어긋나지 않도록 걸러진 결과 기준으로 쪽을 자른다.
        val skip = page.toLong() * size
        val out = mutableListOf<ArticleView>()
        var seen = 0L
        var offset = 0
        val names = relevance.names()
        q.maxResults = RELEVANCE_BATCH
        while (out.size < size) {
            q.firstResult = offset
            val batch = q.resultList
            for (e in batch) {
                if (!e.isRelevant(names)) continue
                if (seen++ >= skip) {
                    out += e.toView()
                    if (out.size == size) break
                }
            }
            if (batch.size < RELEVANCE_BATCH) break
            offset += batch.size
        }
        return out
    }

    private fun ArticleEntity.isRelevant(names: Map<String, String>) =
        sourceType != SourceType.KIS_NEWS_KR.name || relevance.keep(title, symbols, names)

    override fun otherSources(articleIds: Collection<UUID>): Map<UUID, List<ArticleSourceView>> =
        articleIds
            .distinct()
            .chunked(KEY_CHUNK)
            .flatMap { aliases.findByArticleIdInOrderByCollectedAtAscExternalKeyAsc(it) }
            .groupBy({ it.articleId }) { ArticleSourceView(SourceTypeView.valueOf(it.sourceType), it.url, it.collectedAt) }

    override fun collectionCursors(): List<SourceCollectionView> =
        cursors.findAll().map { SourceCollectionView(SourceTypeView.valueOf(it.sourceType), it.lastCollectedUntil) }

    override fun recentGaps(limit: Int): List<CollectionGapView> =
        gaps.findAllByOrderByRecordedAtDesc(PageRequest.of(0, limit)).map {
            CollectionGapView(SourceTypeView.valueOf(it.sourceType), it.query, it.fromAt, it.toAt, it.reason, it.recordedAt)
        }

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
