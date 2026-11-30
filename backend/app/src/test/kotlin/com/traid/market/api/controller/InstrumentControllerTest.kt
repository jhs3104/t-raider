package com.traid.market.api.controller

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.insight.command.application.ApproveThemeCandidateUseCase
import com.traid.insight.query.InsightQuery
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.CandlePageView
import com.traid.market.query.CandleView
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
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
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@WebMvcTest(controllers = [InstrumentController::class])
@Import(ApiTestBeans::class, OverviewAssembler::class)
class InstrumentControllerTest {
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

    private fun bar(at: Instant) = CandleView(at, BigDecimal("1"), BigDecimal("2"), BigDecimal("0.5"), BigDecimal("1.5"), BigDecimal("100"))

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

    @Test
    fun candlesAreReturnedWithTimeAndEmptyJudgments() {
        every { market.instrumentCandlePage(Symbol("005930"), "1d", 120, null) } returns
            CandlePageView(
                listOf(bar(t0)),
                Instant.parse("2026-11-05T15:00:00Z"),
            )
        mvc.get("/api/instruments/005930/candles").andExpect {
            status { isOk() }
            // 시각은 항상 오프셋이 붙은 UTC 문자열이다(화면이 시간대를 추측하지 않는다).
            jsonPath("$.candles[0].time") { value("2026-11-06T00:00:00Z") }
            jsonPath("$.candles[0].close") { value(1.5) }
            jsonPath("$.judgments.length()") { value(0) }
            jsonPath("$.nextBefore") { value("2026-11-05T15:00:00Z") }
        }
    }

    private val sym = Symbol("005930")

    private fun article(
        publishedAt: Instant,
        title: String = "기사",
    ) = ArticleView(
        id = UUID.randomUUID(),
        title = title,
        summary = "",
        url = "https://x.example/a",
        sourceType = SourceTypeView.YONHAP_RSS,
        publisher = null,
        publishedAt = publishedAt,
        symbols = setOf(sym),
        market = Market.KR,
        language = LanguageView.KO,
        backfill = false,
        targetPriority = TargetPriorityView.WATCHLIST,
    )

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

    private fun stubJudgments(vararg all: ArticleView) {
        val byId = all.associateBy { it.id }
        every { judgments.forArticles(any()) } answers {
            firstArg<Collection<UUID>>().filter { it in byId }.associateWith { id ->
                listOf(judgment(byId.getValue(id)), judgment(byId.getValue(id), "ollama:qwen3:30b"))
            }
        }
    }

    @Test
    fun judgmentsCoverOnlyArticlesPublishedSinceTheFirstBar() {
        val before = article(t0.minusSeconds(1), "첫 봉 이전")
        val inside = article(t0.plusSeconds(3_600), "첫 봉 이후")
        every { market.instrumentCandlePage(sym, "1d", 120, null) } returns
            CandlePageView(listOf(bar(t0), bar(t0.plusSeconds(86_400))), null)
        // 하한 없이 물으면 첫 봉 이전 기사도 돌아온다. 컨트롤러가 첫 봉의 시각을 하한으로 넘겨야 한다.
        every { articles.recent(any(), any(), any()) } returns listOf(inside, before)
        every { articles.recent(ArticleFilter(symbols = setOf(sym), publishedFrom = t0), 0, 1000) } returns listOf(inside)
        stubJudgments(before, inside)

        mvc.get("/api/instruments/005930/candles").andExpect {
            status { isOk() }
            jsonPath("$.judgments.length()") { value(2) }
            jsonPath("$.judgments[0].title") { value("첫 봉 이후") }
            jsonPath("$.judgments[1].title") { value("첫 봉 이후") }
            jsonPath("$.judgments[0].articleId") { value(inside.id.toString()) }
            // 상한에 걸리지 않았으면 봉 범위 안 판정이 전부 들어 있고 judgmentsFrom은 없다.
            jsonPath("$.judgmentsFrom") { doesNotExist() }
            jsonPath("$.primaryModelId") { value("jev") }
        }
        io.mockk.verify(exactly = 1) { articles.recent(ArticleFilter(symbols = setOf(sym), publishedFrom = t0), 0, 1000) }
    }

    @Test
    fun judgmentsFromIsTheOldestIncludedArticleWhenTheArticleCapIsHit() {
        // 최신 먼저 1000건(상한): 가장 오래된 것은 t0 + 1000초.
        val capped = (0 until 1000).map { article(t0.plusSeconds(1_000L + (999 - it))) }
        every { market.instrumentCandlePage(sym, "1d", 120, null) } returns CandlePageView(listOf(bar(t0)), null)
        every { articles.recent(ArticleFilter(symbols = setOf(sym), publishedFrom = t0), 0, 1000) } returns capped
        stubJudgments(capped.first())

        mvc.get("/api/instruments/005930/candles").andExpect {
            status { isOk() }
            jsonPath("$.judgments.length()") { value(2) }
            jsonPath("$.judgmentsFrom") { value("2026-11-06T00:16:40Z") }
        }
    }

    @Test
    fun noBarsMeansNoJudgmentsAndNoJudgmentsFromButStillThePrimaryModel() {
        every { judgments.primaryModelId() } returns "ollama:qwen3:30b"
        mvc.get("/api/instruments/005930/candles").andExpect {
            status { isOk() }
            jsonPath("$.judgments.length()") { value(0) }
            jsonPath("$.judgmentsFrom") { doesNotExist() }
            jsonPath("$.primaryModelId") { value("ollama:qwen3:30b") }
        }
        io.mockk.verify(exactly = 0) { articles.recent(any(), any(), any()) }
    }

    @Test
    fun beforeIsPassedThroughAndOlderPagesCarryNoNameOrJudgments() {
        val older = Instant.parse("2026-11-05T15:00:00Z")
        every { market.instrumentCandlePage(Symbol("005930"), "1d", 200, older) } returns
            CandlePageView(
                listOf(
                    CandleView(
                        older.minusSeconds(86_400),
                        BigDecimal("1"),
                        BigDecimal("2"),
                        BigDecimal("0.5"),
                        BigDecimal("1.5"),
                        BigDecimal("100"),
                    ),
                ),
                null,
            )
        mvc.get("/api/instruments/005930/candles?count=200&before=2026-11-05T15:00:00Z").andExpect {
            status { isOk() }
            jsonPath("$.candles.length()") { value(1) }
            jsonPath("$.nextBefore") { doesNotExist() }
            jsonPath("$.judgments.length()") { value(0) }
            jsonPath("$.judgmentsFrom") { doesNotExist() }
            jsonPath("$.primaryModelId") { doesNotExist() }
        }
        io.mockk.verify { market.instrumentCandlePage(Symbol("005930"), "1d", 200, older) }
        mvc.get("/api/instruments/005930/candles?before=yesterday").andExpect { status { isBadRequest() } }
    }

    @Test
    fun candlesCarryTheNameFromAccountThenMasterThenToss() {
        every { account.instrumentNames() } returns mapOf(Symbol("005930") to "삼성전자(관심)")
        mvc.get("/api/instruments/005930/candles").andExpect { jsonPath("$.name") { value("삼성전자(관심)") } }

        every { account.instrumentNames() } returns emptyMap()
        every { listed.names() } returns mapOf(Symbol("005930") to "삼성전자")
        mvc.get("/api/instruments/005930/candles").andExpect { jsonPath("$.name") { value("삼성전자") } }

        every { listed.names() } returns emptyMap()
        nameLookup.names = mapOf(Symbol("005930") to "토스 삼성전자")
        mvc.get("/api/instruments/005930/candles").andExpect { jsonPath("$.name") { value("토스 삼성전자") } }
    }

    @Test
    fun nameIsNullWhenNobodyKnowsIt() {
        mvc.get("/api/instruments/005930/candles").andExpect { jsonPath("$.name") { doesNotExist() } }
    }

    @Test
    fun unknownOrMalformedSymbolGivesEmptyCandlesNot500() {
        every { market.instrumentCandlePage(Symbol("ZZZZ"), any(), any(), any()) } throws IllegalStateException("no such instrument")
        mvc.get("/api/instruments/ZZZZ/candles").andExpect {
            status { isOk() }
            jsonPath("$.candles.length()") { value(0) }
        }
        mvc.get("/api/instruments/bad%20sym/candles").andExpect {
            status { isOk() }
            jsonPath("$.candles.length()") { value(0) }
        }
    }

    @Test
    fun candlesRejectUnknownInterval() {
        mvc.get("/api/instruments/005930/candles?interval=1h").andExpect { status { isBadRequest() } }
    }
}
