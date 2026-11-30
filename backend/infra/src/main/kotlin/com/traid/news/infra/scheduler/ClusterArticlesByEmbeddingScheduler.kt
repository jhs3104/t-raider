package com.traid.news.infra.scheduler

import com.traid.news.infra.config.EmbeddingClusteringProvider
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 사건 묶기 cluster-v2(ADR-0030 1단계, 그림자). 수집과 cluster-v1(CollectArticlesScheduler)과 따로 돈다:
 * 임베딩은 LocalLlmGate의 P5라 오래 기다릴 수 있는데, 그 시간이 수집과 v1의 주기를 늦추지 않게 한다. 꺼져 있으면 아무것도 하지 않는다.
 */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class ClusterArticlesByEmbeddingScheduler(
    private val provider: EmbeddingClusteringProvider,
) {
    private val log = LoggerFactory.getLogger(ClusterArticlesByEmbeddingScheduler::class.java)

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "\${traid.collection.interval:PT10M}")
    fun run() {
        try {
            provider.useCase()?.clusterPending()?.let { log.info("Clustered articles (cluster-v2): {}", it) }
        } catch (e: Exception) {
            log.error("Article clustering (cluster-v2) failed", e)
        }
    }
}
