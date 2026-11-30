package com.traid.market.api.controller

import com.traid.market.query.GlobalIndicatorView
import com.traid.market.query.MarketQuery
import com.traid.market.query.SeriesPointView
import com.traid.support.web.ApiTestBeans
import io.mockk.clearAllMocks
import io.mockk.every
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.math.BigDecimal
import java.time.Instant

@WebMvcTest(controllers = [GlobalIndicatorController::class])
@Import(ApiTestBeans::class)
class GlobalIndicatorControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var market: MarketQuery

    private val t0 = Instant.parse("2026-11-06T21:00:00Z")

    private fun view(
        id: String,
        group: String,
        groupLabel: String,
        value: String? = "520.5",
        configured: Boolean = true,
        status: String? = null,
    ) = GlobalIndicatorView(
        id = id,
        label = id.lowercase(),
        group = group,
        groupLabel = groupLabel,
        unit = "$",
        note = "QQQ ETF로 대신",
        value = value?.let { BigDecimal(it) },
        change = value?.let { BigDecimal("5") },
        changeRate = value?.let { BigDecimal("0.0097") },
        asOf = value?.let { t0 },
        granularity = "INTRADAY",
        series =
            value?.let { listOf(SeriesPointView(t0.minusSeconds(60), BigDecimal("519")), SeriesPointView(t0, BigDecimal(it))) }
                ?: emptyList(),
        source = if (configured) "토스증권" else "출처 미설정",
        configured = configured,
        status = status,
        statusLabel = status?.let { "마감" },
    )

    @BeforeEach
    fun stubs() {
        clearAllMocks()
        every { market.globalIndicators() } returns
            listOf(
                view("NASDAQ100", "US_RISK", "미국 위험 신호", status = "CLOSED"),
                view("VIX", "US_RISK", "미국 위험 신호", value = null),
                view("KOSPI", "KR_INDEX", "국내 지수", value = null, configured = false),
            )
    }

    @Test
    fun globalIndicatorsEndpointShape() {
        mvc.get("/api/global-indicators").andExpect {
            status { isOk() }
            jsonPath("$.asOf") { value("2026-11-07T00:00:00Z") }
            jsonPath("$.groups.length()") { value(2) }
            jsonPath("$.groups[0].id") { value("US_RISK") }
            jsonPath("$.groups[0].label") { value("미국 위험 신호") }
            jsonPath("$.groups[0].indicators.length()") { value(2) }
            jsonPath("$.groups[0].indicators[0].id") { value("NASDAQ100") }
            jsonPath("$.groups[0].indicators[0].unit") { value("$") }
            jsonPath("$.groups[0].indicators[0].note") { value("QQQ ETF로 대신") }
            jsonPath("$.groups[0].indicators[0].value") { value(520.5) }
            jsonPath("$.groups[0].indicators[0].change") { value(5) }
            jsonPath("$.groups[0].indicators[0].changeRate") { value(0.0097) }
            jsonPath("$.groups[0].indicators[0].granularity") { value("INTRADAY") }
            jsonPath("$.groups[0].indicators[0].series.length()") { value(2) }
            jsonPath("$.groups[0].indicators[0].series[1].time") { value("2026-11-06T21:00:00Z") }
            jsonPath("$.groups[0].indicators[0].series[1].value") { value(520.5) }
            jsonPath("$.groups[0].indicators[0].source") { value("토스증권") }
            jsonPath("$.groups[0].indicators[0].configured") { value(true) }
            jsonPath("$.groups[0].indicators[0].status") { value("CLOSED") }
            jsonPath("$.groups[0].indicators[0].statusLabel") { value("마감") }
            jsonPath("$.groups[0].indicators[1].status") { isEmpty() }
            jsonPath("$.groups[0].indicators[1].value") { isEmpty() }
            jsonPath("$.groups[0].indicators[1].configured") { value(true) }
            jsonPath("$.groups[1].id") { value("KR_INDEX") }
            jsonPath("$.groups[1].indicators[0].configured") { value(false) }
            jsonPath("$.groups[1].indicators[0].source") { value("출처 미설정") }
        }
    }
}
