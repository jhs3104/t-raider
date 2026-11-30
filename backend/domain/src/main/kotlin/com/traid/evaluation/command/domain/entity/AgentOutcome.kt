package com.traid.evaluation.command.domain.entity

import com.traid.common.Market
import com.traid.evaluation.command.domain.vo.ScoredAgent
import com.traid.evaluation.command.domain.vo.ScoredVariant
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * 에이전트 메시지 하나의 (변형, 지평) 채점 결과. 한 번만 넣고 고치지 않는다. 해당 일봉이 생길 때까지 넣지 않는다.
 * 집계가 agent를 다시 부르지 않도록 모델·프롬프트 버전·시장·종목·라벨·확률·보류·늦음을 같이 담는다. 수익률은 소수 비율이다.
 */
data class AgentOutcome(
    val messageId: UUID,
    val variant: ScoredVariant,
    val horizonDays: Int,
    val agent: ScoredAgent,
    val modelId: String,
    val promptVersion: String,
    val market: Market,
    /** 시장 전체(분위기)는 빈 문자열. */
    val symbol: String,
    val label: String,
    val probability: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val referenceDay: LocalDate,
    val referencePrice: BigDecimal,
    val endDay: LocalDate,
    val returnValue: BigDecimal?,
    val benchmarkReturn: BigDecimal?,
    val excess: BigDecimal?,
    /** 적중. unknown 분위기는 채점하지 않으므로 null이다. */
    val hit: Boolean?,
    val actionable: Boolean,
    val evaluatedAt: Instant,
) {
    init {
        require(horizonDays > 0) { "horizon" }
    }

    val key: Triple<UUID, ScoredVariant, Int> get() = Triple(messageId, variant, horizonDays)
}
