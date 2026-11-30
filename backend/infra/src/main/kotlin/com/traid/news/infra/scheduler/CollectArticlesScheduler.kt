package com.traid.news.infra.scheduler

import com.traid.news.command.application.ClusterArticlesUseCase
import com.traid.news.command.application.CollectArticlesUseCase
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 시작 10초 뒤 한 번, 이후 이전 실행이 끝난 시점부터 traid.collection.interval마다 수집한다. */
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
        // 수집이 끝날 때마다 묶는다(ADR-0021 6절). 수집이 실패했어도 앞서 저장된 기사는 묶는다.
        try {
            log.info("Clustered articles: {}", clustering.clusterPending())
        } catch (e: Exception) {
            log.error("Article clustering failed", e)
        }
    }
}
