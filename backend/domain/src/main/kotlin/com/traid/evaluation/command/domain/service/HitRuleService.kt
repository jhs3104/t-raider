package com.traid.evaluation.command.domain.service

import com.traid.evaluation.command.domain.vo.Direction
import java.math.BigDecimal

object HitRuleService {
    private val NEUTRAL_BAND = BigDecimal("0.01")

    fun hit(
        direction: Direction,
        excess: BigDecimal,
    ): Boolean =
        when (direction) {
            Direction.POSITIVE -> excess.signum() > 0
            Direction.NEGATIVE -> excess.signum() < 0
            Direction.NEUTRAL -> excess.abs().compareTo(NEUTRAL_BAND) <= 0
        }
}
