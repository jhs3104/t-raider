package com.traid.news.infra.query

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import com.traid.news.infra.file.NewsRelevance
import com.traid.news.infra.persistence.ArticleAliasJpaRepository
import com.traid.news.infra.persistence.ArticleEntity
import com.traid.news.infra.persistence.ArticleJpaRepository
import com.traid.news.infra.persistence.CollectionCursorJpaRepository
import com.traid.news.infra.persistence.CollectionGapJpaRepository
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleSourceView
import com.traid.news.query.ArticleView
import com.traid.news.query.CollectionGapView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceCollectionView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import jakarta.persistence.EntityManager
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

private const val KEY_CHUNK = 500

private const val RELEVANCE_BATCH = 200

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
