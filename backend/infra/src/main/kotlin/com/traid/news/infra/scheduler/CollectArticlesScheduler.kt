package com.traid.news.infra.scheduler

import com.traid.news.command.application.ClusterArticlesUseCase
import com.traid.news.command.application.CollectArticlesUseCase
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class CollectArticlesScheduler(
    private val service: CollectArticlesUseCase,
    private val clustering: ClusterArticlesUseCase,
) {
    private val log = LoggerFactory.getLogger(CollectArticlesScheduler::class.java)

    @Scheduled(initialDelayString = "PT10S", fixedDelayString = "\${traid.collection.interval:PT10M}")
    fun run() {
        try {
            val report = service.collect()
            log.info("Collected articles: {}", report)
        } catch (e: Exception) {
            log.error("Article collection failed", e)
        }
        try {
            log.info("Clustered articles: {}", clustering.clusterPending())
        } catch (e: Exception) {
            log.error("Article clustering failed", e)
        }
    }
}
