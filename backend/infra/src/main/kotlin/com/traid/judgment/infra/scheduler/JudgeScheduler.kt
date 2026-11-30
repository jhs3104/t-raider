package com.traid.judgment.infra.scheduler

import com.traid.judgment.command.application.JudgeArticlesUseCase
import com.traid.support.ollama.LocalLlmGate
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class JudgeScheduler(
    private val service: JudgeArticlesUseCase,
    @Value("\${traid.judgment.batch-size:50}") private val batchSize: Int,
    private val gate: LocalLlmGate,
) {
    private val log = LoggerFactory.getLogger(JudgeScheduler::class.java)

    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "\${traid.judgment.interval:PT5M}")
    fun run() {
        try {
            log.info("Judged articles: {}", service.judgePending(batchSize, deferLocalWhenBacklogged(gate)))
        } catch (e: Exception) {
            log.error("Judgment run failed", e)
        }
    }
}

/** ADR-0021 12절: P0~P3이 30분 넘게 기다리면 로컬 판정 모델(ollama:)만 미룬다. Jev는 LocalLlmGate를 지나지 않는다. */
fun deferLocalWhenBacklogged(gate: LocalLlmGate): (String) -> Boolean {
    val backlogged = LocalLlmGate.tradingWorkIsBacklogged(gate.backlog())
    return { modelId -> backlogged && modelId.startsWith("ollama:") }
}
