package com.traid.market.command.domain.vo

import com.traid.common.SessionStatus
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant

/** changeRate는 소수 비율(0.0084 = 0.84%)이다. */
data class IndexQuote(
    val id: IndexId,
    val value: BigDecimal?,
    val change: BigDecimal?,
    val changeRate: BigDecimal?,
    val asOf: Instant?,
    val status: SessionStatus?,
    val source: String,
    val configured: Boolean,
) {
    companion object {
        private const val RATE_SCALE = 4

        fun rateOf(
            current: BigDecimal,
            previousClose: BigDecimal,
        ): BigDecimal? {
            if (previousClose.signum() == 0) return null
            return (current - previousClose).divide(previousClose, MathContext.DECIMAL64).setScale(RATE_SCALE, RoundingMode.HALF_UP)
        }

        fun unconfigured(
            id: IndexId,
            source: String,
        ) = IndexQuote(id, null, null, null, null, null, source, configured = false)

        fun failed(
            id: IndexId,
            source: String,
        ) = IndexQuote(id, null, null, null, null, null, source, configured = true)
    }
}
