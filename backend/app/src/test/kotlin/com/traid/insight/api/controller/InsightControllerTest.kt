package com.traid.insight.api.controller

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.insight.command.application.ApproveThemeCandidateUseCase
import com.traid.insight.query.InsightQuery
import com.traid.insight.query.ThemeCandidateView
import com.traid.insight.query.ThemeRow
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.CandlePageView
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.support.web.ApiTestBeans
import com.traid.support.web.StubNameLookup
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
import org.springframework.test.web.servlet.post
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@WebMvcTest(controllers = [InsightController::class])
@Import(ApiTestBeans::class, OverviewAssembler::class)
class InsightControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var market: MarketQuery

    @Autowired lateinit var articles: ArticleQuery

    @Autowired lateinit var judgments: JudgmentQuery

    @Autowired lateinit var insight: InsightQuery

    @Autowired lateinit var account: com.traid.account.query.AccountQuery

    @Autowired lateinit var listed: com.traid.market.query.ListedStockQuery

    @Autowired lateinit var nameLookup: StubNameLookup

    @Autowired lateinit var approve: ApproveThemeCandidateUseCase

    private val t0 = Instant.parse("2026-11-06T00:00:00Z")

    @BeforeEach
    fun stubs() {
        clearAllMocks()
        every { articles.recent(any(), any(), any()) } returns emptyList()
        every { judgments.forArticles(any()) } returns emptyMap()
        every { judgments.primaryModelId() } returns "jev"
        every { market.instrumentCandlePage(Symbol("005930"), any(), any(), any()) } returns CandlePageView(emptyList(), null)
        every { account.instrumentNames() } returns emptyMap()
        every { listed.names() } returns emptyMap()
        nameLookup.names = emptyMap()
    }

    private val sym = Symbol("005930")

    private fun judgment(
        a: ArticleView,
        modelId: String = "jev",
    ) = JudgmentView(
        id = UUID.randomUUID(),
        articleId = a.id,
        targetSymbol = sym,
        targetMarket = Market.KR,
        modelId = modelId,
        verdict = VerdictView.POSITIVE,
        probability = BigDecimal("0.8"),
        withheld = false,
        reason = null,
        publishedAt = a.publishedAt,
        judgedAt = a.publishedAt.plusSeconds(60),
        late = false,
        backfill = false,
        promptVersion = "v1",
    )

    @Test
    fun themesAndCandidates() {
        every { insight.themeBoard(any()) } returns
            listOf(ThemeRow("ai", "AI 반도체", 12, BigDecimal("0.5"), BigDecimal("0.7"), listOf(Symbol("005930"))))
        every { account.instrumentNames() } returns emptyMap()
        every { listed.names() } returns mapOf(Symbol("005930") to "삼성전자")
        every { insight.candidates() } returns listOf(ThemeCandidateView("로봇", t0, 4, "PROPOSED"))
        every { insight.briefings() } returns emptyList()
        mvc.get("/api/themes").andExpect {
            jsonPath("$[0].name") { value("AI 반도체") }
            jsonPath("$[0].symbols[0].symbol") { value("005930") }
            jsonPath("$[0].symbols[0].name") { value("삼성전자") }
        }
        mvc.get("/api/theme-candidates").andExpect { jsonPath("$[0].name") { value("로봇") } }
        mvc.get("/api/briefings").andExpect { jsonPath("$.length()") { value(0) } }
    }

    @Test
    fun approveReturnsNotFoundWhenNothingProposed() {
        every { approve.approve("로봇") } returns true
        every { approve.approve("없음") } returns false
        mvc.post("/api/theme-candidates/로봇/approve").andExpect { status { isOk() } }
        mvc.post("/api/theme-candidates/없음/approve").andExpect {
            status { isNotFound() }
            jsonPath("$.error") { exists() }
        }
    }
}
