package com.traid.judgment.infra.scheduler

import com.traid.judgment.command.application.JudgeArticlesUseCase
import com.traid.support.ollama.LocalLlmGate
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 시작 20초 뒤 한 번, 이후 이전 실행이 끝난 시점부터 traid.judgment.interval(기본 PT5M)마다 판정한다. */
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

/**
 * 밀렸을 때 건너뛸지는 판정 쪽 infra가 정한다 (ADR-0021 12절): 로컬 LLM 문에서 매매에 가까운 등급(P0~P3)이 30분 넘게 기다리면
 * 이번 실행의 로컬 판정 모델(ollama:)만 미룬다. 원격 주 판정자(Jev)는 문을 지나지 않으므로 미루지 않는다(의견의 재료다).
 */
fun deferLocalWhenBacklogged(gate: LocalLlmGate): (String) -> Boolean {
    val backlogged = LocalLlmGate.tradingWorkIsBacklogged(gate.backlog())
    return { modelId -> backlogged && modelId.startsWith("ollama:") }
}
