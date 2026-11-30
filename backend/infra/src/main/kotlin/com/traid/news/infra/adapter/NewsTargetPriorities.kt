package com.traid.news.infra.adapter

import com.traid.common.Symbol
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.TargetPriority

/** 시장 전체 뉴스의 우선순위: 기사 종목이 수집 대상이면 그중 가장 높은 우선순위, 아니면 시장 전반(MARKET_KEYWORD). */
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
