package com.traid.news.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol

data class CollectionTarget(
    val query: String,
    val symbol: Symbol?,
    val market: Market?,
    val priority: TargetPriority,
)
