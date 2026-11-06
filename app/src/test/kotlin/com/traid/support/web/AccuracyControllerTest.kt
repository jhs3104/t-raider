package com.traid.support.web

import com.traid.evaluation.query.AccuracyQuery
import com.traid.evaluation.query.AccuracySummary
import com.traid.evaluation.query.Row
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

    @BeforeEach
    fun stubs() {
        clearAllMocks()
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
