package com.traid.news.command.application

import com.traid.common.Symbol
import com.traid.news.command.domain.repository.EventClusterRepository
import com.traid.news.command.domain.service.EmbeddingClusterPolicyService
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterAssignment
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.EmbeddingNeighbor
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class ClusterReport(
    val articles: Int,
    val opened: Int,
    val repeats: Int,
    val failed: Int,
)

/**
 * 사건 묶기 cluster-v2(ADR-0030, 0031). 유일한 묶기 방식이고, 여기서 연 묶음(NEW)이 매매 의견과 공시 판정을 부른다.
 * 임베딩이나 검색에 실패한 기사는 넣지 않고 다음 순환에서 다시 한다. 묶지 못한 기사는 NEW인지 모르므로 의견을 부르지 않는다.
 */
class ClusterArticlesByEmbeddingUseCase(
    private val clusters: EventClusterRepository,
    private val embeddings: TitleEmbeddingStore,
    private val names: () -> Map<Symbol, String>,
    private val clock: Clock,
    private val lookback: Duration = Duration.ofHours(72),
    private val newId: () -> UUID = UUID::randomUUID,
) {
    private val log = LoggerFactory.getLogger(ClusterArticlesByEmbeddingUseCase::class.java)
    private val version = EmbeddingClusterPolicyService.ALGORITHM_VERSION

    fun clusterPending(limit: Int = 500): ClusterReport {
        val now = clock.instant()
        val pending =
            clusters.unclustered(now.minus(lookback), limit, version).sortedWith(compareBy({ it.first.publishedAt }, { it.first.id }))
        if (pending.isEmpty()) return ClusterReport(0, 0, 0, 0)
        val nameMap =
            try {
                names()
            } catch (e: Exception) {
                log.warn("listed stock names unavailable for clustering: {}", e.javaClass.simpleName)
                emptyMap()
            }

        fun removeWords(target: ClusterTarget) = listOfNotNull(target.symbol?.value, target.symbol?.let { nameMap[it] })

        fun entryOf(
            article: ClusterArticle,
            target: ClusterTarget,
        ) = TitleEmbeddingEntry(
            article.id,
            target,
            article.kind,
            article.publishedAt,
            EmbeddingClusterPolicyService.embeddingText(article.title, removeWords(target)),
        )

        // 모인 뉴스를 한 번에 넣고, 기사마다 검색한다. 아직 묶이지 않은 문서는 검색에 나와도 묶음이 없어 쓰이지 않는다.
        val added =
            try {
                embeddings.add(
                    pending
                        .filter { it.first.kind == ArticleKind.NEWS }
                        .flatMap { (a, targets) -> targets.map { entryOf(a, it) } }
                        .filter { it.text.isNotBlank() },
                )
                true
            } catch (e: Exception) {
                log.warn("adding title embeddings failed: {}", e.javaClass.simpleName)
                false
            }
        var opened = 0
        var repeats = 0
        var failed = 0
        for ((article, targets) in pending) {
            if (article.kind == ArticleKind.NEWS && !added) {
                failed++
                continue
            }
            try {
                val assignments = mutableListOf<ClusterAssignment>()
                for (target in targets) {
                    val since = article.publishedAt.minus(EmbeddingClusterPolicyService.openWindow(target, article.kind))
                    val open = clusters.openClusters(target, article.kind, since, version)
                    val neighbors = if (article.kind == ArticleKind.NEWS) neighbors(entryOf(article, target), since) else emptyList()
                    assignments += EmbeddingClusterPolicyService.assign(article, target, open, neighbors, removeWords(target), now, newId)
                }
                clusters.save(assignments)
                opened += assignments.count { it.cluster != null }
                repeats += assignments.count { it.cluster == null }
            } catch (e: Exception) {
                failed++
                log.warn("cluster-v2 failed for article {}: {}", article.id, e.javaClass.simpleName)
            }
        }
        return ClusterReport(pending.size, opened, repeats, failed)
    }

    private fun neighbors(
        entry: TitleEmbeddingEntry,
        since: Instant,
    ): List<EmbeddingNeighbor> {
        if (entry.text.isBlank()) return emptyList()
        val matches = embeddings.nearest(entry, since, EmbeddingClusterPolicyService.NEIGHBORS).filter { it.articleId != entry.articleId }
        if (matches.isEmpty()) return emptyList()
        val clusterOf = clusters.clustersOf(matches.map { it.articleId }, entry.target, version)
        return matches.mapNotNull { m -> clusterOf[m.articleId]?.let { EmbeddingNeighbor(m.articleId, it, m.similarity) } }
    }
}
