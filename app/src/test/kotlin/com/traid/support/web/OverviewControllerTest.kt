package com.traid.support.web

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
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleSourceView
import com.traid.news.query.ArticleView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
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
import java.time.Instant
import java.util.UUID

@WebMvcTest(controllers = [OverviewController::class, NewsController::class])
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

    private fun article(symbols: Set<String> = setOf("005930")) =
        ArticleView(
            id = UUID.randomUUID(),
            title = "삼성전자 뉴스",
            summary = "요약",
            url = "https://x.example/a",
            sourceType = SourceTypeView.NAVER_NEWS,
            publisher = "x.example",
            publishedAt = t0,
            symbols = symbols.map(::Symbol).toSet(),
            market = Market.KR,
            language = LanguageView.KO,
            backfill = false,
            targetPriority = TargetPriorityView.HOLDING,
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

    @Test
    fun namesComeFromAccountThenListedStocksThenCodeWithOneLookup() {
        val a = article(setOf("005930", "000660", "999999"))
        every { articles.recent(any(), 0, any()) } returns listOf(a, a)
        mvc.get("/api/news").andExpect {
            status { isOk() }
            jsonPath("$[0].symbols[0].name") { value("삼성전자") }
            jsonPath("$[0].symbols[1].name") { value("SK하이닉스") }
            jsonPath("$[0].symbols[2].name") { value("999999") }
            jsonPath("$[1].symbols[1].name") { value("SK하이닉스") }
        }
        verify(exactly = 1) { listed.names() }
    }

    @Test
    fun newsSourcesStartWithTheArticleRowThenOtherSourcesInCollectOrder() {
        val a = article().copy(sourceType = SourceTypeView.KIS_NEWS_KR, url = "", publisher = "한국경제")
        val single = article()
        every { articles.recent(any(), 0, any()) } returns listOf(a, single)
        every { articles.otherSources(listOf(a.id, single.id)) } returns
            mapOf(
                a.id to
                    listOf(
                        ArticleSourceView(SourceTypeView.KIS_NEWS_KR, "", t0.plusSeconds(60)),
                        ArticleSourceView(SourceTypeView.YONHAP_RSS, "https://yna.example/1", t0.plusSeconds(120)),
                    ),
            )
        mvc.get("/api/news").andExpect {
            status { isOk() }
            jsonPath("$[0].url") { value("") }
            jsonPath("$[0].sources.length()") { value(3) }
            jsonPath("$[0].sources[0].sourceType") { value("KIS_NEWS_KR") }
            jsonPath("$[0].sources[0].publisher") { value("한국경제") }
            jsonPath("$[0].sources[0].url") { value("") }
            jsonPath("$[0].sources[1].sourceType") { value("KIS_NEWS_KR") }
            jsonPath("$[0].sources[2].sourceType") { value("YONHAP_RSS") }
            jsonPath("$[0].sources[2].publisher") { value(null) }
            jsonPath("$[0].sources[2].url") { value("https://yna.example/1") }
            jsonPath("$[1].sources.length()") { value(1) }
            jsonPath("$[1].sources[0].sourceType") { value("NAVER_NEWS") }
            jsonPath("$[1].sources[0].url") { value("https://x.example/a") }
        }
    }

    @Test
    fun newsItemWithoutPrimaryJudgmentHasNullJudgment() {
        val a = article()
        every { articles.recent(any(), 0, any()) } returns listOf(a)
        every { judgments.forArticles(any()) } returns
            mapOf(a.id to listOf(judgment(a, "kev", "0.9", false)))
        mvc.get("/api/news").andExpect {
            status { isOk() }
            jsonPath("$[0].articleId") { value(a.id.toString()) }
            jsonPath("$[0].symbols[0].symbol") { value("005930") }
            jsonPath("$[0].symbols[0].name") { value("삼성전자") }
            jsonPath("$[0].owned") { value(true) }
            jsonPath("$[0].sourceType") { value("NAVER_NEWS") }
            jsonPath("$[0].judgment") { value(null) }
            jsonPath("$[0].otherJudgments[0].modelId") { value("kev") }
        }
    }

    @Test
    fun withheldFlagFollowsThreshold() {
        val a = article()
        every { articles.recent(any(), 0, any()) } returns listOf(a)
        every { judgments.forArticles(any()) } returns
            mapOf(
                a.id to
                    listOf(
                        judgment(a, "jev", "0.55", withheld = true),
                        judgment(a, "ollama:qwen", "0.9", withheld = false, reason = "실적 호조"),
                    ),
            )
        mvc.get("/api/news").andExpect {
            jsonPath("$[0].judgment.modelId") { value("jev") }
            jsonPath("$[0].judgment.withheld") { value(true) }
            jsonPath("$[0].judgment.label") { value("판단 보류") }
            jsonPath("$[0].judgment.probability") { value(0.55) }
            jsonPath("$[0].judgment.reason") { value("실적 호조") }
            jsonPath("$[0].otherJudgments[0].withheld") { value(false) }
            jsonPath("$[0].otherJudgments[0].label") { value("호재") }
        }
    }

    @Test
    fun newsVerdictFilterKeepsOnlyMatchingPrimaryJudgments() {
        val held = article()
        val sure = article()
        every { articles.recent(any(), 0, any()) } returns listOf(held, sure)
        every { judgments.forArticles(any()) } returns
            mapOf(
                held.id to listOf(judgment(held, "jev", "0.5", withheld = true)),
                sure.id to listOf(judgment(sure, "jev", "0.9", withheld = false)),
            )
        mvc.get("/api/news?verdict=WITHHELD").andExpect {
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].articleId") { value(held.id.toString()) }
        }
        mvc.get("/api/news?verdict=POSITIVE").andExpect {
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].articleId") { value(sure.id.toString()) }
        }
    }

    @Test
    fun newsOwnedAndMarketFiltersGoToTheQuery() {
        every { articles.recent(ArticleFilter(market = Market.US, symbols = setOf(Symbol("005930"))), 0, 30) } returns emptyList()
        mvc.get("/api/news?market=US&owned=true").andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }

    @Test
    fun badNewsParametersAreRejectedWithKoreanMessage() {
        mvc.get("/api/news?verdict=MAYBE").andExpect {
            status { isBadRequest() }
            jsonPath("$.error") { exists() }
        }
        mvc.get("/api/news?market=JP").andExpect { status { isBadRequest() } }
    }
}
