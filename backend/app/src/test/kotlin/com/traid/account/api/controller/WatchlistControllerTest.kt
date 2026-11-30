package com.traid.account.api.controller

import com.traid.account.command.application.WatchlistService
import com.traid.account.query.AccountQuery
import com.traid.account.query.WatchlistView
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.web.ApiTestBeans
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.Instant

@WebMvcTest(controllers = [WatchlistController::class])
@Import(ApiTestBeans::class)
class WatchlistControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var service: WatchlistService

    @Autowired lateinit var account: AccountQuery

    @BeforeEach
    fun reset() {
        clearAllMocks()
        every { service.add(Symbol("005930"), any(), any()) } just runs
        every { service.remove(Symbol("005930")) } just runs
        every { account.watchlist() } returns
            listOf(WatchlistView(Symbol("005930"), Market.KR, "삼성전자", Instant.parse("2026-11-07T00:00:00Z")))
    }

    private fun post(body: String) =
        mvc.post("/api/watchlist") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    @Test
    fun listsWatchlist() {
        mvc.get("/api/watchlist").andExpect {
            jsonPath("$[0].symbol") { value("005930") }
            jsonPath("$[0].market") { value("KR") }
            jsonPath("$[0].name") { value("삼성전자") }
        }
    }

    @Test
    fun watchlistPostValidatesSymbol() {
        post("""{"symbol":"not a symbol!","market":"KR","name":"x"}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.error") { exists() }
        }
        post("""{"symbol":"005930","market":"JP","name":"x"}""").andExpect { status { isBadRequest() } }
        post("""{"symbol":"005930","market":"KR","name":" "}""").andExpect { status { isBadRequest() } }
        post("not json").andExpect { status { isBadRequest() } }
        verify(exactly = 0) { service.add(Symbol("005930"), any(), any()) }
    }

    @Test
    fun watchlistPostAddsValidItem() {
        post("""{"symbol":"005930","market":"KR","name":"삼성전자"}""").andExpect { status { isOk() } }
        verify { service.add(Symbol("005930"), Market.KR, "삼성전자") }
    }

    @Test
    fun deleteRemovesAndRejectsBadSymbol() {
        mvc.delete("/api/watchlist/005930").andExpect { status { isNoContent() } }
        verify { service.remove(Symbol("005930")) }
        mvc.delete("/api/watchlist/bad%20sym").andExpect { status { isBadRequest() } }
    }
}
