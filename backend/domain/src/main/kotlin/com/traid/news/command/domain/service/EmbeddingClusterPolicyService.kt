package com.traid.news.command.domain.service

import com.traid.news.command.domain.entity.EventCluster
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterAssignment
import com.traid.news.command.domain.vo.ClusterRole
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.EmbeddingNeighbor
import com.traid.news.command.domain.vo.EventClusterMember
import com.traid.news.command.domain.vo.OpenCluster
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * 사건 묶기 cluster-v2(ADR-0030 4절). 뉴스는 제목 임베딩의 코사인 유사도로, 공시는 cluster-v1의 정해진 키로 묶는다.
 * 단위, 열린 기간, NEW/REPEAT의 뜻은 cluster-v1과 같다. 문턱은 맞게 묶는지로 정한 값이 아니라 시작값이다.
 */
object EmbeddingClusterPolicyService {
    const val ALGORITHM_VERSION = "cluster-v2"

    /** cluster-v2의 벡터는 이 모델로만 만든다. 모델을 바꾸면 벡터를 서로 비교할 수 없으므로 algorithm_version도 바꾼다. */
    const val EMBEDDING_MODEL = "bge-m3"
    const val JOIN_SIMILARITY = 0.85
    const val AMBIGUOUS_SIMILARITY = 0.75
    const val NEIGHBORS = 20
    val AMBIGUOUS_WINDOW: Duration = ClusterArticlesPolicyService.AMBIGUOUS_WINDOW

    fun openWindow(
        target: ClusterTarget,
        kind: ArticleKind,
    ): Duration = ClusterArticlesPolicyService.openWindow(target, kind)

    /** cluster-v1과 같은 정규화를 거친 제목만 임베딩한다. */
    fun embeddingText(
        title: String,
        removeWords: Collection<String>,
    ): String = TitleNormalizerService.normalize(title, removeWords)

    /** neighbors는 같은 대상·종류에서 이미 cluster-v2로 묶인 (기사, 대상) 가운데 가까운 것들이다. */
    fun assign(
        article: ClusterArticle,
        target: ClusterTarget,
        open: List<OpenCluster>,
        neighbors: List<EmbeddingNeighbor>,
        removeWords: Collection<String>,
        now: Instant,
        newId: () -> UUID,
    ): ClusterAssignment {
        if (article.kind == ArticleKind.DISCLOSURE) {
            return ClusterArticlesPolicyService.assign(ALGORITHM_VERSION, article, target, open, removeWords, now, newId)
        }
        val window = openWindow(target, article.kind)
        val candidates =
            open.filter {
                it.cluster.kind == article.kind &&
                    it.cluster.target == target &&
                    !it.lastPublishedAt.isBefore(article.publishedAt.minus(window))
            }
        val best =
            candidates
                .mapNotNull { c -> score(article, c, neighbors)?.let { c to it } }
                .filter { (c, s) -> joins(article, c, s) }
                .sortedWith(
                    compareByDescending<Pair<OpenCluster, Score>> { it.second.similarity }
                        .thenBy { it.first.cluster.firstPublishedAt }
                        .thenBy { it.first.cluster.createdAt }
                        .thenBy { it.first.cluster.id },
                ).firstOrNull()
        if (best != null) {
            val (c, s) = best
            return ClusterAssignment(
                EventClusterMember(c.cluster.id, article.id, target, ALGORITHM_VERSION, ClusterRole.REPEAT, s.similarity, s.matched, now),
                null,
            )
        }
        val cluster = EventCluster(newId(), target, article.kind, article.id, article.publishedAt, ALGORITHM_VERSION, now)
        return ClusterAssignment(
            EventClusterMember(cluster.id, article.id, target, ALGORITHM_VERSION, ClusterRole.NEW, null, null, now),
            cluster,
        )
    }

    private data class Score(
        val similarity: Double,
        val matched: UUID,
    )

    private fun score(
        article: ClusterArticle,
        cluster: OpenCluster,
        neighbors: List<EmbeddingNeighbor>,
    ): Score? {
        cluster.recentMembers.firstOrNull { it.url.isNotBlank() && it.url == article.url }?.let { return Score(1.0, it.id) }
        return neighbors
            .filter { it.clusterId == cluster.cluster.id && it.articleId != article.id }
            .map { Score(it.similarity, it.articleId) }
            .sortedWith(compareByDescending<Score> { it.similarity }.thenBy { it.matched })
            .firstOrNull()
    }

    private fun joins(
        article: ClusterArticle,
        cluster: OpenCluster,
        s: Score,
    ): Boolean =
        when {
            s.similarity >= JOIN_SIMILARITY -> true
            s.similarity >= AMBIGUOUS_SIMILARITY ->
                Duration.between(cluster.lastPublishedAt, article.publishedAt).abs() <= AMBIGUOUS_WINDOW
            else -> false
        }
}
