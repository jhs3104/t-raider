package com.traid.common

import java.math.BigDecimal
import java.math.MathContext

/** 수익률은 비율이다 (0.03 = 3%). */
object Returns {
    fun simple(
        base: BigDecimal?,
        end: BigDecimal?,
    ): BigDecimal? = if (base == null || end == null || base.signum() == 0) null else end.subtract(base).divide(base, MathContext.DECIMAL64)
}
