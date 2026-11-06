package com.traid.judgment.infra

import com.traid.judgment.command.application.JudgeArticlesService
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 시작 20초 뒤 한 번, 이후 이전 실행이 끝난 시점부터 traid.judgment.interval(기본 PT5M)마다 판정한다. */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class JudgeScheduler(
    private val service: JudgeArticlesService,
    @Value("\${traid.judgment.batch-size:50}") private val batchSize: Int,
) {
    private val log = LoggerFactory.getLogger(JudgeScheduler::class.java)

    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "\${traid.judgment.interval:PT5M}")
    fun run() {
        try {
            log.info("Judged articles: {}", service.judgePending(batchSize))
        } catch (e: Exception) {
            log.error("Judgment run failed", e)
        }
    }
}
