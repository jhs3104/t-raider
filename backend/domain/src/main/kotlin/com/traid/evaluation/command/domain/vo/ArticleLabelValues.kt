package com.traid.evaluation.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol

enum class LabelValue { POSITIVE, NEGATIVE, NEUTRAL }

data class LabelTarget(
    val symbol: Symbol?,
    val market: Market,
)
