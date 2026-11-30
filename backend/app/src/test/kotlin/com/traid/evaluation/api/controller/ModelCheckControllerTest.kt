package com.traid.evaluation.api.controller

import com.traid.common.Market
import com.traid.evaluation.command.application.InvalidLabelException
import com.traid.evaluation.command.application.ModelCheckUseCase
import com.traid.evaluation.query.LabelEntryView
import com.traid.evaluation.query.LabelQueueItemView
import com.traid.evaluation.query.LabelTargetView
import com.traid.evaluation.query.LabelValueView
import com.traid.evaluation.query.ModelCheckGateView
import com.traid.evaluation.query.ModelCheckReportView
import com.traid.support.web.ApiTestBeans
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import java.time.Instant
import java.util.UUID

@TestConfiguration
class ModelCheckTestBeans {
    @Bean fun modelCheckService(): ModelCheckUseCase = io.mockk.mockk()
}

@WebMvcTest(controllers = [ModelCheckController::class])
@Import(ApiTestBeans::class, ModelCheckTestBeans::class)
class ModelCheckControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var service: ModelCheckUseCase

    private val id = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val target = LabelTargetView("005930", "삼성전자", Market.KR)
    private val entry =
        LabelEntryView(id, target, LabelValueView.POSITIVE, Instant.parse("2026-11-19T00:00:00Z"), null, 1, "제목", "https://x.example")

    @BeforeEach
    fun reset() {
        clearAllMocks()
    }

    private fun put(body: String) =
        mvc.put("/api/model-check/labels") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun delete(body: String) =
        mvc.delete("/api/model-check/labels") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    @Test
    fun queueReturnsItemsWithoutJudgmentFields() {
        every { service.nextToLabel(Market.KR, 5) } returns
            listOf(LabelQueueItemView(id, target, "제목", "요약", "연합", Instant.parse("2026-11-19T00:00:00Z"), "https://x.example"))
        mvc.get("/api/model-check/queue?market=KR&limit=5").andExpect {
            status { isOk() }
            jsonPath("$[0].title") { value("제목") }
            jsonPath("$[0].target.symbol") { value("005930") }
            jsonPath("$[0].target.market") { value("KR") }
            jsonPath("$[0].verdict") { doesNotExist() }
            jsonPath("$[0].probability") { doesNotExist() }
            jsonPath("$[0].reason") { doesNotExist() }
        }
    }

    @Test
    fun queueValidatesParams() {
        mvc.get("/api/model-check/queue?market=JP").andExpect { status { isBadRequest() } }
        mvc.get("/api/model-check/queue?limit=0").andExpect { status { isBadRequest() } }
        mvc.get("/api/model-check/queue?limit=9999").andExpect { status { isBadRequest() } }
        mvc.get("/api/model-check/queue?limit=x").andExpect { status { isBadRequest() } }
    }

    @Test
    fun putLabelsAndReturnsEntry() {
        every { service.label(id, "005930", Market.KR, LabelValueView.POSITIVE, "메모") } returns entry
        put("""{"articleId":"$id","target":{"symbol":"005930","market":"KR"},"label":"POSITIVE","note":"메모"}""").andExpect {
            status { isOk() }
            jsonPath("$.label") { value("POSITIVE") }
            jsonPath("$.revision") { value(1) }
        }
    }

    @Test
    fun putAcceptsMarketWideTarget() {
        every { service.label(id, null, Market.US, LabelValueView.NEUTRAL, null) } returns entry
        put("""{"articleId":"$id","target":{"market":"US"},"label":"NEUTRAL"}""").andExpect { status { isOk() } }
    }

    @Test
    fun putRejectsBadInput() {
        put("""{"articleId":"nope","target":{"market":"KR"},"label":"POSITIVE"}""").andExpect { status { isBadRequest() } }
        put("""{"articleId":"$id","target":{"market":"KR"},"label":"MAYBE"}""").andExpect { status { isBadRequest() } }
        put("""{"articleId":"$id","target":{"market":"XX"},"label":"POSITIVE"}""").andExpect { status { isBadRequest() } }
        put("""{"articleId":"$id","label":"POSITIVE"}""").andExpect { status { isBadRequest() } }
        put("""{"target":{"market":"KR"},"label":"POSITIVE"}""").andExpect { status { isBadRequest() } }
        put("""{"articleId":"$id","target":{"market":"KR"},"label":"POSITIVE","note":"${"x".repeat(501)}"}""").andExpect {
            status { isBadRequest() }
        }
        put("not json").andExpect { status { isBadRequest() } }
        verify(exactly = 0) { service.label(any(), any(), any(), any(), any()) }
    }

    @Test
    fun putTurnsServiceRejectionIntoBadRequest() {
        every { service.label(any(), any(), any(), any(), any()) } throws InvalidLabelException("기사를 찾지 못했습니다")
        put("""{"articleId":"$id","target":{"symbol":"005930","market":"KR"},"label":"POSITIVE"}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.error") { value("기사를 찾지 못했습니다") }
        }
    }

    @Test
    fun deleteRemovesOrReports404() {
        every { service.unlabel(id, "005930", Market.KR) } returns true
        delete("""{"articleId":"$id","target":{"symbol":"005930","market":"KR"}}""").andExpect { status { isOk() } }
        every { service.unlabel(id, "005930", Market.KR) } returns false
        delete("""{"articleId":"$id","target":{"symbol":"005930","market":"KR"}}""").andExpect { status { isNotFound() } }
        delete("""{"articleId":"$id"}""").andExpect { status { isBadRequest() } }
    }

    @Test
    fun recentLabelsReportAndStatus() {
        every { service.recentLabels(20) } returns listOf(entry)
        every { service.report() } returns ModelCheckReportView(0, LabelValueView.entries, emptyList())
        every { service.status() } returns ModelCheckGateView(37, 12, 100, false)
        mvc.get("/api/model-check/labels").andExpect { jsonPath("$[0].title") { value("제목") } }
        mvc.get("/api/model-check/labels?limit=0").andExpect { status { isBadRequest() } }
        mvc.get("/api/model-check/report").andExpect { jsonPath("$.nLabeled") { value(0) } }
        mvc.get("/api/model-check/status").andExpect {
            jsonPath("$.labeledKr") { value(37) }
            jsonPath("$.labeledUs") { value(12) }
            jsonPath("$.targetPerMarket") { value(100) }
            jsonPath("$.done") { value(false) }
        }
    }
}
