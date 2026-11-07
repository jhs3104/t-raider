package com.traid.news.infra

import com.traid.news.command.application.CollectArticlesService
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 시작 10초 뒤 한 번, 이후 이전 실행이 끝난 시점부터 traid.collection.interval마다 수집한다. */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class CollectArticlesScheduler(
    private val service: CollectArticlesService,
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
    }
}
