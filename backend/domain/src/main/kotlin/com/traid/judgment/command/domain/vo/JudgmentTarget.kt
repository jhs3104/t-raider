package com.traid.judgment.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol

sealed interface JudgmentTarget {
    data class Stock(
        val symbol: Symbol,
        val market: Market,
    ) : JudgmentTarget

    data class MarketWide(
        val market: Market,
    ) : JudgmentTarget
}
