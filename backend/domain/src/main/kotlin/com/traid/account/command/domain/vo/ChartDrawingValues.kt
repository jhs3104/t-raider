package com.traid.account.command.domain.vo

import java.time.Instant

enum class DrawingKind { HORIZONTAL, TREND }

enum class DrawingInterval(
    val code: String,
) {
    DAILY("1d"),
    MINUTE("1m"),
    ;

    companion object {
        fun of(code: String): DrawingInterval? = entries.firstOrNull { it.code == code }
    }
}

data class DrawingPoint(
    val time: Instant,
    val price: Double,
)
