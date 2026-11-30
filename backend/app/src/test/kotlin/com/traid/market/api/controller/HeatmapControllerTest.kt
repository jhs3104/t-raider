package com.traid.market.api.controller

import com.traid.market.query.HeatmapItemView
import com.traid.market.query.HeatmapQuery
import com.traid.market.query.HeatmapSectorView
import com.traid.market.query.HeatmapView
import com.traid.support.web.ApiTestBeans
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.time.Instant

@WebMvcTest(controllers = [HeatmapController::class])
@Import(ApiTestBeans::class)
class HeatmapControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var heatmaps: HeatmapQuery

    @Test
    fun returnsSectorsWithNullChangeWhenQuoteMissing() {
        every { heatmaps.heatmap("sp500") } returns
            HeatmapView(
                "sp500",
                "S&P500",
                Instant.parse("2026-11-10T01:00:00Z"),
                "SPY 보유 종목",
                "CLOSED",
                "마감",
                listOf(
                    HeatmapSectorView(
                        "정보기술",
                        listOf(HeatmapItemView("AAPL", "Apple Inc", 7.8, 0.012), HeatmapItemView("MSFT", "Microsoft Corp", 6.2, null)),
                    ),
                ),
            )

        mvc.get("/api/heatmaps/sp500").andExpect {
            status { isOk() }
            jsonPath("$.index") { value("sp500") }
            jsonPath("$.asOf") { value("2026-11-10T01:00:00Z") }
            jsonPath("$.source") { value("SPY 보유 종목") }
            jsonPath("$.sessionStatus") { value("CLOSED") }
            jsonPath("$.sectors[0].name") { value("정보기술") }
            jsonPath("$.sectors[0].items[0].symbol") { value("AAPL") }
            jsonPath("$.sectors[0].items[0].changeRate") { value(0.012) }
            jsonPath("$.sectors[0].items[1].changeRate") { value(null) }
        }
    }

    @Test
    fun unknownIndexIs404() {
        every { heatmaps.heatmap("dow") } returns null

        mvc.get("/api/heatmaps/dow").andExpect { status { isNotFound() } }
    }
}
