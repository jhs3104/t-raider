package com.traid.news.infra.adapter

import com.traid.common.Symbol
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.TargetPriority

object NewsTargetPriorities {
    fun of(
        symbols: Set<Symbol>,
        targets: List<CollectionTarget>,
    ): TargetPriority =
        targets
            .filter { it.symbol != null && it.symbol in symbols && it.priority != TargetPriority.MARKET_KEYWORD }
            .minOfOrNull { it.priority.ordinal }
            ?.let { TargetPriority.entries[it] }
            ?: TargetPriority.MARKET_KEYWORD
}
