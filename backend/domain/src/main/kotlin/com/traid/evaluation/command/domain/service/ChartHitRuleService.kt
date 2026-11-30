package com.traid.evaluation.command.domain.service

import com.traid.evaluation.command.domain.vo.ChartCall
import java.math.BigDecimal

/** ADR 0014. 방향 판정은 초과수익이 중립 구간(±1%)을 벗어나야 맞다. 중립은 구간 안이어야 맞다. */
object ChartHitRuleService {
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
