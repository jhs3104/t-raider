package com.traid.common

import kotlin.test.Test
import kotlin.test.assertEquals

class MarketTest {
    @Test
    fun infersMarketFromSymbolShape() {
        assertEquals(Market.KR, Market.inferFrom("005930"))
        assertEquals(Market.KR, Market.inferFrom("0126Z0"))
        assertEquals(Market.US, Market.inferFrom("AAPL"))
        assertEquals(Market.US, Market.inferFrom("GOOGLE"))
        assertEquals(Market.US, Market.inferFrom("BRK.B"))
    }
}
