package com.traid.evaluation.api.controller

import com.traid.evaluation.query.AccuracyQuery
import com.traid.evaluation.query.AccuracySummary
import com.traid.evaluation.query.ChartAccuracyQuery
import com.traid.evaluation.query.ChartAccuracyRow
import com.traid.evaluation.query.Row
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
import java.math.BigDecimal

@WebMvcTest(controllers = [AccuracyController::class])
@Import(ApiTestBeans::class)
class AccuracyControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var accuracy: AccuracyQuery

    @Autowired lateinit var chartAccuracy: ChartAccuracyQuery

    @BeforeEach
    fun stubs() {
        clearAllMocks()
        every { chartAccuracy.byModel() } returns emptyList()
        every { accuracy.summary(any(), any()) } returns
            AccuracySummary(listOf(Row("jev", 10, 6, BigDecimal("0.6"))), emptyList(), emptyList())
    }

    @Test
    fun accuracyReturnsSummary() {
        mvc.get("/api/accuracy?horizon=5&includeLate=true").andExpect {
            status { isOk() }
            jsonPath("$.horizon") { value(5) }
            jsonPath("$.includeLate") { value(true) }
            jsonPath("$.byModel[0].key") { value("jev") }
            jsonPath("$.byModel[0].hitRate") { value(0.6) }
            jsonPath("$.byMarket.length()") { value(0) }
        }
        verify { accuracy.summary(5, true) }
    }

    @Test
    fun chartJudgmentSectionIsSeparateFromArticleStats() {
        every { chartAccuracy.byModel() } returns listOf(ChartAccuracyRow("ollama:qwen3:8b", 8, 5, BigDecimal("0.625"), 2))
        mvc.get("/api/accuracy").andExpect {
            jsonPath("$.byModel[0].key") { value("jev") }
            jsonPath("$.chartJudgment[0].key") { value("ollama:qwen3:8b") }
            jsonPath("$.chartJudgment[0].judged") { value(8) }
            jsonPath("$.chartJudgment[0].withheld") { value(2) }
            jsonPath("$.chartJudgment[0].hitRate") { value(0.625) }
        }
    }

    @Test
    fun accuracyRejectsHorizonOtherThanOneOrFive() {
        mvc.get("/api/accuracy?horizon=3").andExpect {
            status { isBadRequest() }
            jsonPath("$.error") { exists() }
        }
        mvc.get("/api/accuracy?horizon=abc").andExpect { status { isBadRequest() } }
        verify(exactly = 0) { accuracy.summary(any(), any()) }
    }

    @Test
    fun accuracyDefaultsToOneDayWithoutLate() {
        mvc.get("/api/accuracy").andExpect { status { isOk() } }
        verify { accuracy.summary(1, false) }
    }
}
