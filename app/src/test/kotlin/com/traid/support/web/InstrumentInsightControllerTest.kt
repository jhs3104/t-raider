package com.traid.support.web

import com.traid.common.Symbol
import com.traid.insight.command.application.ApproveThemeCandidateService
import com.traid.insight.query.InsightQuery
import com.traid.insight.query.ThemeCandidateView
import com.traid.insight.query.ThemeRow
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.CandlePageView
import com.traid.market.query.CandleView
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleQuery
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

@WebMvcTest(controllers = [InstrumentController::class, InsightController::class])
@Import(ApiTestBeans::class, OverviewAssembler::class)
class InstrumentInsightControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var market: MarketQuery

    @Autowired lateinit var articles: ArticleQuery

    @Autowired lateinit var judgments: JudgmentQuery

    @Autowired lateinit var insight: InsightQuery

    @Autowired lateinit var account: com.traid.account.query.AccountQuery

    @Autowired lateinit var listed: com.traid.market.query.ListedStockQuery

    @Autowired lateinit var nameLookup: StubNameLookup

    @Autowired lateinit var approve: ApproveThemeCandidateService

    private val t0 = Instant.parse("2026-11-06T00:00:00Z")

    private fun bar(at: Instant) = CandleView(at, BigDecimal("1"), BigDecimal("2"), BigDecimal("0.5"), BigDecimal("1.5"), BigDecimal("100"))

    @BeforeEach
    fun stubs() {
        clearAllMocks()
        every { articles.recent(any(), any(), any()) } returns emptyList()
        every { judgments.forArticles(any()) } returns emptyMap()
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
