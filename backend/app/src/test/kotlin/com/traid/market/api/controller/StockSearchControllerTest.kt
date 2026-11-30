package com.traid.market.api.controller

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.ListedStockView
import com.traid.support.web.ApiTestBeans
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@WebMvcTest(controllers = [StockSearchController::class])
@Import(ApiTestBeans::class)
class StockSearchControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var stocks: ListedStockQuery

    @BeforeEach
    fun reset() {
        clearAllMocks()
        every { stocks.search(any(), any()) } returns listOf(ListedStockView(Symbol("000660"), "SK하이닉스", Market.KR, Exchange.KOSPI))
    }

    @Test
    fun searchesByName() {
        mvc.get("/api/stocks") { param("q", "하이닉스") }.andExpect {
            status { isOk() }
            jsonPath("$[0].symbol") { value("000660") }
            jsonPath("$[0].market") { value("KR") }
            jsonPath("$[0].name") { value("SK하이닉스") }
            jsonPath("$[0].exchange") { value("KOSPI") }
        }
        verify { stocks.search("하이닉스", 10) }
    }

    @Test
    fun clampsLimitAndRejectsLongQuery() {
        mvc
            .get("/api/stocks") {
                param("q", "a")
                param("limit", "500")
            }.andExpect { status { isOk() } }
        verify { stocks.search("a", 30) }
        mvc.get("/api/stocks") { param("q", "x".repeat(51)) }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun exchangeIsNullWhenUnknown() {
        every { stocks.search(any(), any()) } returns listOf(ListedStockView(Symbol("NVDA"), "엔비디아", Market.US))
        mvc.get("/api/stocks") { param("q", "엔비디아") }.andExpect {
            status { isOk() }
            jsonPath("$[0].exchange") { value(null) }
        }
    }
}
