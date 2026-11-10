package com.traid.support.web

import com.traid.account.command.application.ChartDrawingService
import com.traid.account.command.domain.DrawingInterval
import com.traid.account.query.ChartDrawingQuery
import com.traid.account.query.ChartDrawingView
import com.traid.common.Symbol
import io.mockk.clearAllMocks
import io.mockk.every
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

@WebMvcTest(controllers = [ChartDrawingController::class])
@Import(ApiTestBeans::class)
class ChartDrawingControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var service: ChartDrawingService

    @Autowired lateinit var query: ChartDrawingQuery

    private val sym = Symbol("005930")
    private val view =
        ChartDrawingView(
            "3f2b8a52-0000-4000-8000-000000000001",
            "HORIZONTAL",
            "1d",
            71200.0,
            null,
            null,
            Instant.parse("2026-11-07T00:00:00Z"),
        )

    @BeforeEach
    fun reset() {
        clearAllMocks()
        every { query.drawings(sym, "1d") } returns listOf(view)
        every { service.addHorizontal(sym, any(), any()) } returns mockDrawing()
        every { service.addTrend(sym, any(), any(), any()) } returns mockDrawing()
        every { service.remove(sym, any()) } returns Unit
        every { service.clear(sym, any()) } returns Unit
    }

    private fun mockDrawing() =
        com.traid.account.command.domain.ChartDrawing(
            java.util.UUID.randomUUID(),
            sym,
            DrawingInterval.DAILY,
            com.traid.account.command.domain.DrawingKind.HORIZONTAL,
            1.0,
            null,
            null,
            Instant.EPOCH,
        )

    private fun post(body: String) =
        mvc.post("/api/instruments/005930/drawings") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    @Test
    fun listsDrawings() {
        mvc.get("/api/instruments/005930/drawings?interval=1d").andExpect {
            jsonPath("$[0].kind") { value("HORIZONTAL") }
            jsonPath("$[0].price") { value(71200.0) }
        }
        mvc.get("/api/instruments/005930/drawings?interval=5m").andExpect { status { isBadRequest() } }
    }

    @Test
    fun addsHorizontalAndTrend() {
        post("""{"interval":"1d","kind":"HORIZONTAL","price":71200}""").andExpect { status { isCreated() } }
        verify { service.addHorizontal(sym, DrawingInterval.DAILY, 71200.0) }
        post(
            """{"interval":"1d","kind":"TREND","from":{"time":"2026-11-01T00:00:00Z","price":70000},"to":{"time":"2026-11-05T00:00:00Z","price":71000}}""",
        ).andExpect { status { isCreated() } }
        verify { service.addTrend(sym, DrawingInterval.DAILY, any(), any()) }
    }

    @Test
    fun rejectsBadBodies() {
        post("""{"interval":"1d","kind":"HORIZONTAL"}""").andExpect { status { isBadRequest() } }
        post(
            """{"interval":"1d","kind":"TREND","from":{"time":"2026-11-01T00:00:00Z","price":1}}""",
        ).andExpect { status { isBadRequest() } }
        post("""{"interval":"1d","kind":"CIRCLE"}""").andExpect { status { isBadRequest() } }
        post("""{"interval":"1x","kind":"HORIZONTAL","price":1}""").andExpect { status { isBadRequest() } }
        post("not json").andExpect { status { isBadRequest() } }
    }

    @Test
    fun deletesOneOrClearsAll() {
        mvc.delete("/api/instruments/005930/drawings/3f2b8a52-0000-4000-8000-000000000001").andExpect { status { isNoContent() } }
        mvc.delete("/api/instruments/005930/drawings/nope").andExpect { status { isBadRequest() } }
        mvc.delete("/api/instruments/005930/drawings?interval=1d").andExpect { status { isNoContent() } }
        verify { service.clear(sym, DrawingInterval.DAILY) }
    }
}
