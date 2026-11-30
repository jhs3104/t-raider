package com.traid.news.command.application

import com.traid.common.Symbol
import com.traid.news.command.domain.repository.EventClusterRepository
import com.traid.news.command.domain.service.ClusterArticlesPolicyService
import com.traid.news.command.domain.vo.ClusterAssignment
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.util.UUID

data class ClusterReport(
    val articles: Int,
    val opened: Int,
    val repeats: Int,
    val failed: Int,
)

/**
 * 사건 묶기 (ADR-0021 6절, `cluster-v1`). 수집이 끝날 때마다 아직 묶지 않은 기사를 (발행 시각, ID) 순서로 하나씩 넣는다.
 * LLM을 쓰지 않는다. 같은 입력에는 같은 결과가 나온다.
 */
class ClusterArticlesUseCase(
    private val clusters: EventClusterRepository,
    /** 종목 코드 → 이름(상장 종목 표). 제목에서 그 대상의 이름을 빼는 데 쓴다. 읽지 못하면 코드만 뺀다. */
    private val names: () -> Map<Symbol, String>,
    private val clock: Clock,
    /** 이 기간 안에 발행된 기사만 묶는다. 묶음의 열린 기간(48시간)보다 넉넉하게 둔다. */
    private val lookback: Duration = Duration.ofHours(72),
    private val newId: () -> UUID = UUID::randomUUID,
) {
    private val log = LoggerFactory.getLogger(ClusterArticlesUseCase::class.java)

    fun clusterPending(limit: Int = 500): ClusterReport {
        val now = clock.instant()
        val pending = clusters.unclustered(now.minus(lookback), limit)
        if (pending.isEmpty()) return ClusterReport(0, 0, 0, 0)
        val nameMap =
            try {
                names()
            } catch (e: Exception) {
                log.warn("listed stock names unavailable for clustering: {}", e.javaClass.simpleName)
                emptyMap()
            }
        var opened = 0
        var repeats = 0
        var failed = 0
        for ((article, targets) in pending.sortedWith(compareBy({ it.first.publishedAt }, { it.first.id }))) {
            try {
                val assignments = mutableListOf<ClusterAssignment>()
                for (target in targets) {
                    val window = ClusterArticlesPolicyService.openWindow(target, article.kind)
                    val open = clusters.openClusters(target, article.kind, article.publishedAt.minus(window))
                    val remove = listOfNotNull(target.symbol?.value, target.symbol?.let { nameMap[it] })
                    assignments += ClusterArticlesPolicyService.assign(article, target, open, remove, now, newId)
                }
                clusters.save(assignments)
                opened += assignments.count { it.cluster != null }
                repeats += assignments.count { it.cluster == null }
            } catch (e: Exception) {
                // 묶지 못한 기사는 NEW인지 모르므로 의견을 부르지 않는다. 다음 실행에서 다시 한다.
                failed++
                log.warn("clustering failed for article {}: {}", article.id, e.javaClass.simpleName)
            }
        }
        return ClusterReport(pending.size, opened, repeats, failed)
    }
}
