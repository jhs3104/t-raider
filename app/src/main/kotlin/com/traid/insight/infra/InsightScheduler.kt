package com.traid.insight.infra

import com.traid.insight.command.application.ClassifyThemesService
import com.traid.insight.command.application.WriteBriefingsService
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 테마 분류는 30분마다, 국제 정세 브리핑은 3시간마다(이전 실행이 끝난 시점부터). */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class InsightScheduler(
    private val classify: ClassifyThemesService,
    private val briefings: WriteBriefingsService,
) {
    private val log = LoggerFactory.getLogger(InsightScheduler::class.java)

    @Scheduled(initialDelayString = "PT40S", fixedDelayString = "PT30M")
    fun classifyThemes() {
        try {
            log.info("Classified themes: {}", classify.classifyPending())
        } catch (e: Exception) {
            log.error("Theme classification run failed", e)
        }
    }

    @Scheduled(initialDelayString = "PT60S", fixedDelayString = "PT3H")
    fun writeBriefings() {
        try {
            log.info("Wrote briefings: {}", briefings.writePending())
        } catch (e: Exception) {
            log.error("Briefing run failed", e)
        }
    }
}
