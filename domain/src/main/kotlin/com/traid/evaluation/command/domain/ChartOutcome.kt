package com.traid.evaluation.command.domain

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 차트 판정의 방향. 판정 컨텍스트의 enum을 가져오지 않고 같은 이름으로 따로 둔다. */
enum class ChartCall { UP, DOWN, NEUTRAL }

/** ADR 0014. 방향 판정은 초과수익이 중립 구간(±1%)을 벗어나야 맞다. 중립은 구간 안이어야 맞다. */
object ChartHitRule {
    val BAND: BigDecimal = BigDecimal("0.01")

    /** 거래일 수. 기준 봉 다음 5번째 거래일 종가까지 잰다. */
    const val HORIZON = 5

    fun hit(
        call: ChartCall,
        excess: BigDecimal,
    ): Boolean =
        when (call) {
            ChartCall.UP -> excess > BAND
            ChartCall.DOWN -> excess < BAND.negate()
            ChartCall.NEUTRAL -> excess.abs() <= BAND
        }
}

/** 차트 판정 하나의 5거래일 결과. 한 번 저장하면 고치지 않는다. */
data class ChartOutcome(
    val judgmentId: UUID,
    val modelId: String,
    val market: Market,
    val probability: BigDecimal,
    val withheld: Boolean,
    val asOfBar: LocalDate,
    val endBar: LocalDate,
    val return5d: BigDecimal,
    val benchmarkReturn5d: BigDecimal,
    val excess5d: BigDecimal,
    val hit: Boolean,
    val evaluatedAt: Instant,
)

interface ChartOutcomeRepository {
    fun save(outcome: ChartOutcome)

    fun evaluatedIds(ids: Collection<UUID>): Set<UUID>
}
