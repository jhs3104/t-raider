package com.traid.news.infra.adapter

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.vo.TargetPriority
import com.traid.news.infra.target
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class NewsTargetPrioritiesTest {
    private val targets =
        listOf(
            target("a", "000001", Market.KR, TargetPriority.INDEX_MEMBER),
            target("b", "000002", Market.KR, TargetPriority.WATCHLIST),
            target("c", "000003", Market.KR, TargetPriority.HOLDING),
        )

    private fun p(vararg s: String) = NewsTargetPriorities.of(s.map(::Symbol).toSet(), targets)

    @Test
    fun usesHighestMatchingTargetElseMarketWide() {
        assertEquals(TargetPriority.HOLDING, p("000001", "000002", "000003"))
        assertEquals(TargetPriority.WATCHLIST, p("000001", "000002"))
        assertEquals(TargetPriority.INDEX_MEMBER, p("000001"))
        assertEquals(TargetPriority.MARKET_KEYWORD, p("999999"))
        assertEquals(TargetPriority.MARKET_KEYWORD, p())
    }
}
