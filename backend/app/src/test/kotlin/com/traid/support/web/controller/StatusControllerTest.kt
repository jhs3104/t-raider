package com.traid.support.web.controller

import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.ModelUsageView
import com.traid.news.query.ArticleQuery
import com.traid.news.query.CollectionGapView
import com.traid.news.query.EmbeddingClusteringOffReasonView
import com.traid.news.query.EmbeddingClusteringQuery
import com.traid.news.query.EmbeddingClusteringStatusView
import com.traid.news.query.SourceCollectionView
import com.traid.news.query.SourceTypeView
import com.traid.support.web.ApiTestBeans
import com.traid.support.web.assembler.OverviewAssembler
import io.mockk.clearAllMocks
import io.mockk.every
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.time.Instant

@WebMvcTest(controllers = [StatusController::class])
@Import(ApiTestBeans::class, OverviewAssembler::class)
class StatusControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var articles: ArticleQuery

    @Autowired lateinit var judgments: JudgmentQuery

    @Autowired lateinit var embeddingClustering: EmbeddingClusteringQuery

    private val t0 = Instant.parse("2026-11-07T00:00:00Z")

    @BeforeEach
    fun stubs() {
        clearAllMocks()
        every { articles.collectionCursors() } returns listOf(SourceCollectionView(SourceTypeView.DART, t0))
        every { articles.recentGaps(any()) } returns
            listOf(CollectionGapView(SourceTypeView.KIS_NEWS_KR, "삼성전자", t0.minusSeconds(600), t0, "TRUNCATED", t0))
        every { judgments.modelUsage() } returns
            listOf(
                ModelUsageView("jev", false, 0, 50000),
                ModelUsageView("ollama:qwen", true, 12, 50000),
            )
        every { embeddingClustering.status() } returns
            EmbeddingClusteringStatusView("cluster-v2", "ollama:bge-m3", false, EmbeddingClusteringOffReasonView.VECTOR_EXTENSION_MISSING)
    }

    @Test
    fun statusShowsUnconfiguredSources() {
        mvc.get("/api/status").andExpect {
            status { isOk() }
            jsonPath("$.sources[?(@.name=='토스증권')].configured") { value(false) }
            jsonPath("$.sources[?(@.name=='한국투자증권 뉴스')].configured") { value(false) }
            jsonPath("$.sources[?(@.name=='연합뉴스')].configured") { value(true) }
            jsonPath("$.sources[?(@.name=='네이버 뉴스')]") { isEmpty() }
            jsonPath("$.sources[?(@.name=='DART')].lastSuccessAt") { value("2026-11-07T00:00:00Z") }
            jsonPath("$.sources[?(@.name=='SEC EDGAR')].configured") { value(false) }
            jsonPath("$.sources[?(@.name=='FRED')].configured") { value(false) }
            jsonPath("$.sources[?(@.name=='한국투자증권')].configured") { value(false) }
            jsonPath("$.sources[?(@.name=='Ollama')].configured") { value(false) }
            jsonPath("$.sources[?(@.name=='jev')].configured") { value(false) }
            jsonPath("$.sources[?(@.name=='ollama:qwen')].configured") { value(true) }
            jsonPath("$.gaps[0].source") { value("한국투자증권 뉴스(국내)") }
            jsonPath("$.gaps[0].reason") { value("TRUNCATED") }
            jsonPath("$.models[0].modelId") { value("jev") }
            jsonPath("$.models[1].callsThisMonth") { value(12) }
            jsonPath("$.models[1].limit") { value(50000) }
            jsonPath("$.embeddingClustering.algorithmVersion") { value("cluster-v2") }
            jsonPath("$.embeddingClustering.modelId") { value("ollama:bge-m3") }
            jsonPath("$.embeddingClustering.enabled") { value(false) }
            jsonPath("$.embeddingClustering.offReason") { value("VECTOR_EXTENSION_MISSING") }
        }
    }
}
