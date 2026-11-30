package com.traid.judgment.api.controller

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.application.ChartJudgeResult
import com.traid.judgment.command.application.JudgeChartUseCase
import com.traid.judgment.command.domain.entity.ChartJudgment
import com.traid.judgment.command.domain.vo.ChartDirection
import com.traid.judgment.query.ChartJudgmentQuery
import com.traid.judgment.query.ChartJudgmentView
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
import org.springframework.test.web.servlet.post
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@WebMvcTest(controllers = [ChartJudgmentController::class])
@Import(ApiTestBeans::class)
class ChartJudgmentControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var service: JudgeChartUseCase

    @Autowired lateinit var query: ChartJudgmentQuery

    private val sym = Symbol("005930")
    private val id = UUID.randomUUID()
    private val domain =
        ChartJudgment(
            id,
            sym,
            Market.KR,
            null,
            "1d",
            LocalDate.parse("2026-11-06"),
            "ollama:qwen3:8b",
            "chart-v1",
            ChartDirection.UP,
            BigDecimal("0.72"),
            listOf("지지선 위"),
            71200.0,
            "{}",
            Instant.parse("2026-11-06T08:00:00Z"),
        )
    private val view =
        ChartJudgmentView(
            id,
            sym,
            Market.KR,
            "KOSPI",
            LocalDate.parse("2026-11-06"),
            "ollama:qwen3:8b",
            "chart-v1",
            "UP",
            BigDecimal("0.72"),
            false,
            listOf("지지선 위"),
            71200.0,
            Instant.parse("2026-11-06T08:00:00Z"),
        )

    @BeforeEach
    fun reset() {
        clearAllMocks()
        every { service.enabled } returns true
        every { service.modelId } returns "ollama:qwen3:8b"
        every { query.forSymbol(sym, any()) } returns listOf(view)
    }

    @Test
    fun listsJudgmentsWithModelState() {
        mvc.get("/api/instruments/005930/chart-judgments").andExpect {
            status { isOk() }
            jsonPath("$.enabled") { value(true) }
            jsonPath("$.modelId") { value("ollama:qwen3:8b") }
            jsonPath("$.judgments[0].direction") { value("UP") }
            jsonPath("$.judgments[0].directionLabel") { value("상승") }
            jsonPath("$.judgments[0].withheld") { value(false) }
            jsonPath("$.judgments[0].promptVersion") { value("chart-v1") }
            jsonPath("$.judgments[0].asOfBar") { value("2026-11-06") }
            jsonPath("$.judgments[0].reasons[0]") { value("지지선 위") }
        }
    }

    @Test
    fun listReportsDisabledWhenModelIsNotConfigured() {
        every { service.enabled } returns false
        every { query.forSymbol(sym, any()) } returns emptyList()
        mvc.get("/api/instruments/005930/chart-judgments").andExpect {
            status { isOk() }
            jsonPath("$.enabled") { value(false) }
            jsonPath("$.modelId") { doesNotExist() }
            jsonPath("$.judgments.length()") { value(0) }
        }
    }

    @Test
    fun postCreatesAJudgment() {
        every { service.judge(sym, Market.KR) } returns ChartJudgeResult.Created(domain)
        mvc.post("/api/instruments/005930/chart-judgments").andExpect {
            status { isOk() }
            jsonPath("$.created") { value(true) }
            jsonPath("$.judgment.direction") { value("UP") }
        }
    }

    @Test
    fun postReturnsTheExistingJudgmentForTheSameBar() {
        every { service.judge(sym, Market.KR) } returns ChartJudgeResult.AlreadyJudged(domain)
        mvc.post("/api/instruments/005930/chart-judgments").andExpect {
            status { isOk() }
            jsonPath("$.created") { value(false) }
            jsonPath("$.judgment.id") { value(id.toString()) }
        }
    }

    @Test
    fun postWithoutConfiguredModelIs503() {
        every { service.judge(sym, Market.KR) } returns ChartJudgeResult.Disabled
        mvc.post("/api/instruments/005930/chart-judgments").andExpect {
            status { isServiceUnavailable() }
            jsonPath("$.error") { exists() }
        }
    }

    @Test
    fun modelFailuresAreBadGatewayAndNoBarsIs422() {
        every { service.judge(sym, Market.KR) } returns ChartJudgeResult.Unreachable("down")
        mvc.post("/api/instruments/005930/chart-judgments").andExpect { status { isBadGateway() } }
        every { service.judge(sym, Market.KR) } returns ChartJudgeResult.Invalid("bad")
        mvc.post("/api/instruments/005930/chart-judgments").andExpect { status { isBadGateway() } }
        every { service.judge(sym, Market.KR) } returns ChartJudgeResult.NoData
        mvc.post("/api/instruments/005930/chart-judgments").andExpect { status { isUnprocessableContent() } }
    }

    @Test
    fun badSymbolIs400() {
        mvc.post("/api/instruments/bad%20code!/chart-judgments").andExpect { status { isBadRequest() } }
    }
}
