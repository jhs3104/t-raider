package com.traid.evaluation.infra.scheduler

import com.traid.evaluation.command.application.EvaluateAgentMessagesService
import com.traid.evaluation.command.application.EvaluateChartJudgmentsService
import com.traid.evaluation.command.application.EvaluateJudgmentsService
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 시작 1분 뒤 한 번, 이후 이전 실행이 끝난 시점부터 traid.evaluation.interval(기본 PT1H)마다 평가한다. */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class EvaluationScheduler(
    private val service: EvaluateJudgmentsService,
    private val chartService: EvaluateChartJudgmentsService,
    private val agentService: EvaluateAgentMessagesService,
) {
    private val log = LoggerFactory.getLogger(EvaluationScheduler::class.java)

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "\${traid.evaluation.interval:PT1H}")
    fun run() {
        try {
            log.info("Evaluated judgments: {}", service.evaluatePending())
        } catch (e: Exception) {
            log.error("Evaluation run failed", e)
        }
        // 차트 판정은 기사 판정과 따로 채점하고 따로 집계한다.
        try {
            log.info("Evaluated chart judgments: {}", chartService.evaluatePending())
        } catch (e: Exception) {
            log.error("Chart evaluation run failed", e)
        }
        // 에이전트 메시지(공시 판정, 분위기, 의견)는 판정·차트 판정과 따로 채점한다(ADR-0021 9절).
        try {
            log.info("Evaluated agent messages: {}", agentService.evaluatePending())
        } catch (e: Exception) {
            log.error("Agent evaluation run failed", e)
        }
    }
}
