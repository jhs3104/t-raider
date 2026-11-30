package com.traid.evaluation.command.domain.service

import java.math.BigDecimal
import java.math.MathContext

/** 수익률은 비율이다 (0.03 = 3%). */
object Returns {
    /** 기준가가 0이거나 어느 쪽이든 없으면 null. */
    fun simple(
        base: BigDecimal?,
        end: BigDecimal?,
    ): BigDecimal? = if (base == null || end == null || base.signum() == 0) null else end.subtract(base).divide(base, MathContext.DECIMAL64)
}
