package com.traid.evaluation.infra.scheduler

import com.traid.evaluation.command.application.EvaluateAgentMessagesUseCase
import com.traid.evaluation.command.application.EvaluateChartJudgmentsUseCase
import com.traid.evaluation.command.application.EvaluateJudgmentsUseCase
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class EvaluationScheduler(
    private val service: EvaluateJudgmentsUseCase,
    private val chartService: EvaluateChartJudgmentsUseCase,
    private val agentService: EvaluateAgentMessagesUseCase,
) {
    private val log = LoggerFactory.getLogger(EvaluationScheduler::class.java)

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "\${traid.evaluation.interval:PT1H}")
    fun run() {
        try {
            log.info("Evaluated judgments: {}", service.evaluatePending())
        } catch (e: Exception) {
            log.error("Evaluation run failed", e)
        }
        try {
            log.info("Evaluated chart judgments: {}", chartService.evaluatePending())
        } catch (e: Exception) {
            log.error("Chart evaluation run failed", e)
        }
        // 에이전트 메시지는 따로 채점한다(ADR-0021 9절).
        try {
            log.info("Evaluated agent messages: {}", agentService.evaluatePending())
        } catch (e: Exception) {
            log.error("Agent evaluation run failed", e)
        }
    }
}
