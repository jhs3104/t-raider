package com.traid.insight.infra.scheduler

import com.traid.insight.command.application.ClassifyThemesUseCase
import com.traid.insight.command.application.WriteBriefingsUseCase
import com.traid.support.ollama.LocalLlmGate
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 테마 분류는 30분마다, 국제 정세 브리핑은 3시간마다(이전 실행이 끝난 시점부터). */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class InsightScheduler(
    private val classify: ClassifyThemesUseCase,
    private val briefings: WriteBriefingsUseCase,
    private val gate: LocalLlmGate,
) {
    private val log = LoggerFactory.getLogger(InsightScheduler::class.java)

    @Scheduled(initialDelayString = "PT40S", fixedDelayString = "PT30M")
    fun classifyThemes() {
        if (backlogged("theme classification")) return
        try {
            log.info("Classified themes: {}", classify.classifyPending())
        } catch (e: Exception) {
            log.error("Theme classification run failed", e)
        }
    }

    @Scheduled(initialDelayString = "PT60S", fixedDelayString = "PT3H")
    fun writeBriefings() {
        if (backlogged("briefings")) return
        try {
            log.info("Wrote briefings: {}", briefings.writePending())
        } catch (e: Exception) {
            log.error("Briefing run failed", e)
        }
    }

    /** 밀렸을 때 건너뛸지는 insight infra가 정한다 (ADR-0021 12절): 매매에 가까운 등급(P0~P3)이 30분 넘게 기다리면 이번 실행을 건너뛴다. */
    private fun backlogged(what: String): Boolean {
        val skip = LocalLlmGate.tradingWorkIsBacklogged(gate.backlog())
        if (skip) log.info("Skipped {}: the local LLM gate is backlogged with trading work", what)
        return skip
    }
}
