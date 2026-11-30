package com.traid.support.web.controller

import com.traid.account.query.AccountQuery
import com.traid.common.Market
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import com.traid.insight.query.InsightQuery
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.IndexQuoteView
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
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
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@WebMvcTest(controllers = [OverviewController::class])
@Import(ApiTestBeans::class, OverviewAssembler::class)
class OverviewControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var market: MarketQuery

    @Autowired lateinit var articles: ArticleQuery

    @Autowired lateinit var judgments: JudgmentQuery

    @Autowired lateinit var account: AccountQuery

    @Autowired lateinit var insight: InsightQuery

    @Autowired lateinit var listed: ListedStockQuery

    private val t0 = Instant.parse("2026-11-06T23:00:00Z")

    private fun index(
        id: String,
        rate: String? = null,
        configured: Boolean = true,
    ) = IndexQuoteView(
        id = id,
        label = id.lowercase(),
        value = rate?.let { BigDecimal("100") },
        change = rate?.let { BigDecimal("1") },
        changeRate = rate?.let { BigDecimal(it) },
        asOf = rate?.let { t0 },
        status = if (rate != null) SessionStatus.CLOSED else null,
        source = if (configured) "FRED" else "미설정",
        configured = configured,
    )

    private fun judgment(
        a: ArticleView,
        modelId: String,
        probability: String,
        withheld: Boolean,
        reason: String? = null,
        symbol: String? = "005930",
    ) = JudgmentView(
        id = UUID.randomUUID(),
        articleId = a.id,
        targetSymbol = symbol?.let(::Symbol),
        targetMarket = Market.KR,
        modelId = modelId,
        verdict = VerdictView.POSITIVE,
        probability = BigDecimal(probability),
        withheld = withheld,
        reason = reason,
        publishedAt = t0,
        judgedAt = t0.plusSeconds(60),
        late = false,
        backfill = false,
        promptVersion = "v1",
    )

    @BeforeEach
    fun stubs() {
        clearAllMocks()
        every { market.indexBoard() } returns
            listOf(
                index("NASDAQ_COMPOSITE", "-0.0112"),
                index("SP500", "0.0030"),
                index("NASDAQ100", "0.0010"),
                index("KOSPI200_NIGHT_FUTURES", configured = false),
                index("KOSPI", "0.0050"),
            )
        every { articles.recent(any(), any(), any()) } returns emptyList()
        every { judgments.forArticles(any()) } returns emptyMap()
        every { articles.otherSources(any()) } returns emptyMap()
        every { judgments.primaryModelId() } returns "jev"
        every { judgments.modelUsage() } returns emptyList()
        every { articles.collectionCursors() } returns emptyList()
        every { account.ownedSymbols() } returns setOf(Symbol("005930"))
        every { account.instrumentNames() } returns mapOf(Symbol("005930") to "삼성전자")
        every { listed.names() } returns mapOf(Symbol("005930") to "삼성(상장명)", Symbol("000660") to "SK하이닉스")
        every { insight.themeBoard(any()) } returns emptyList()
        every { insight.briefings() } returns emptyList()
    }

    @Test
    fun overviewHasIndicesInBoardOrder() {
        mvc.get("/api/overview").andExpect {
            status { isOk() }
            jsonPath("$.indices.length()") { value(5) }
            jsonPath("$.indices[0].id") { value("NASDAQ_COMPOSITE") }
            jsonPath("$.indices[0].statusLabel") { value("마감") }
            jsonPath("$.indices[3].id") { value("KOSPI200_NIGHT_FUTURES") }
            jsonPath("$.indices[3].configured") { value(false) }
            jsonPath("$.indices[3].value") { doesNotExist() }
            jsonPath("$.indices[4].id") { value("KOSPI") }
            jsonPath("$.usImpact.nasdaqChangeRate") { value(-0.0112) }
            jsonPath("$.usImpact.nightFuturesChangeRate") { value(null) }
            // t0 = 2026-11-06T23:00Z = 뉴욕 11월 6일 18:00. FRED 종가의 날짜를 그대로 적는다.
            jsonPath("$.usImpact.text") { value("나스닥 -1.12% (11월 6일 종가), 야간선물 출처 미설정") }
            jsonPath("$.news.length()") { value(0) }
            jsonPath("$.themes.length()") { value(0) }
            jsonPath("$.briefings.length()") { value(0) }
        }
    }
}
