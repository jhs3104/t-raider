package com.traid.agent.api.controller

import com.traid.agent.query.AgentInputView
import com.traid.agent.query.AgentKindView
import com.traid.agent.query.AgentMessageFilter
import com.traid.agent.query.AgentMessageQuery
import com.traid.agent.query.AgentMessageView
import com.traid.agent.query.AgentStatsView
import com.traid.agent.query.AgentSummaryView
import com.traid.agent.query.DeliberationStepView
import com.traid.agent.query.InputKindView
import com.traid.agent.query.OpinionActionView
import com.traid.agent.query.OpinionQueueView
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.evaluation.query.AgentAccuracyQuery
import com.traid.evaluation.query.AgentAccuracyRowView
import com.traid.evaluation.query.AgentAccuracyView
import com.traid.evaluation.query.MoodBaselineView
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import com.traid.support.web.ApiTestBeans
import com.traid.support.web.assembler.OverviewAssembler
import com.traid.trading.query.LimitsUsageView
import com.traid.trading.query.OrderView
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.TradingQuery
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@TestConfiguration
class AgentTestBeans {
    @Bean fun agentMessageQuery(): AgentMessageQuery = mockk()

    @Bean fun agentAccuracyQuery(): AgentAccuracyQuery = mockk()

    @Bean fun eventClusterQuery(): EventClusterQuery = mockk()

    @Bean fun tradingQuery(): TradingQuery = mockk()

    @Bean fun overviewAssembler(): OverviewAssembler = mockk()
}

@WebMvcTest(controllers = [AgentController::class])
@Import(ApiTestBeans::class, AgentTestBeans::class)
class AgentControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var messages: AgentMessageQuery

    @Autowired lateinit var accuracy: AgentAccuracyQuery

    @Autowired lateinit var clusters: EventClusterQuery

    @Autowired lateinit var trading: TradingQuery

    @Autowired lateinit var articles: ArticleQuery

    @Autowired lateinit var judgments: JudgmentQuery

    @Autowired lateinit var names: OverviewAssembler

    private val now = Instant.parse("2026-11-07T00:00:00Z")
    private val opinionId = UUID.fromString("00000000-0000-0000-0000-0000000000a1")
    private val moodId = UUID.fromString("00000000-0000-0000-0000-0000000000a2")
    private val judgmentId = UUID.fromString("00000000-0000-0000-0000-0000000000b1")
    private val clusterId = UUID.fromString("00000000-0000-0000-0000-0000000000c1")
    private val articleId = UUID.fromString("00000000-0000-0000-0000-0000000000d1")

    private fun message(
        id: UUID,
        agent: AgentKindView,
        label: String,
        symbol: Symbol? = Symbol("005930"),
    ) = AgentMessageView(
        id = id,
        agent = agent,
        modelId = "ollama:qwen3:30b",
        promptVersion = if (agent == AgentKindView.MARKET_MOOD) "mood-v1" else "opinion-v1",
        ruleVersion = if (agent == AgentKindView.MARKET_MOOD) "mood-score-v1" else null,
        market = Market.KR,
        symbol = symbol,
        sessionDate = if (agent == AgentKindView.MARKET_MOOD) LocalDate.parse("2026-11-07") else null,
        subjectArticleId = null,
        triggerClusterId = if (agent == AgentKindView.TRADE_OPINION) clusterId else null,
        label = label,
        opinionAction = if (agent == AgentKindView.TRADE_OPINION) OpinionActionView.BUY else null,
        moodState = null,
        disclosureImpact = null,
        probability = BigDecimal("0.84"),
        threshold = BigDecimal("0.6"),
        withheld = false,
        late = false,
        reasons = listOf("수주 공시"),
        details = mapOf("basis" to listOf("news")),
        triggerKind = "EVENT",
        latencyMs = 1800,
        createdAt = now.minusSeconds(600),
    )

    private val limits =
        LimitsUsageView(
            PaperBookView.RULES,
            LocalDate.parse("2026-11-07"),
            0,
            10,
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            0,
            5,
            BigDecimal("1000000"),
            false,
        )

    private fun order(
        id: String,
        agentMessageIds: List<String>,
    ) = OrderView(
        id = id,
        book = PaperBookView.RULES,
        mode = "PAPER",
        status = "FILLED",
        kind = "LIMIT",
        ruleId = "entry.opinion",
        symbol = "005930",
        market = Market.KR,
        side = "BUY",
        quantity = 3,
        limitPrice = BigDecimal("61200"),
        createdAt = now.minusSeconds(300),
        reason = null,
        inputValues = emptyMap(),
        judgmentIds = emptyList(),
        limits = limits,
        fillPrice = BigDecimal("61200"),
        optimisticFill = true,
        agentMessageIds = agentMessageIds,
    )

    @BeforeEach
    fun stubs() {
        clearAllMocks()
        every { names.namesOf(any()) } answers { firstArg<Collection<Symbol>>().associateWith { "삼성전자" } }
    }

    @Test
    fun summaryUsesSinceHoursFromTheClock() {
        every { messages.summary(any()) } answers {
            AgentSummaryView(
                firstArg(),
                "ollama:qwen3:30b",
                true,
                listOf(AgentStatsView(AgentKindView.TRADE_OPINION, 12, 3, 1, BigDecimal("0.25"), 1800, 4200, 1, BigDecimal("0.0769"))),
                emptyList(),
                OpinionQueueView(null, true, 0, 0, 0, 0, 0, 0, 0, emptyMap(), null, 0),
                listOf("버린 출력이 5%를 넘었습니다"),
            )
        }
        mvc.get("/api/agents/summary?sinceHours=6").andExpect {
            status { isOk() }
            jsonPath("$.since") { value("2026-11-06T18:00:00Z") }
            jsonPath("$.llmModelId") { value("ollama:qwen3:30b") }
            jsonPath("$.agents[0].agent") { value("TRADE_OPINION") }
            jsonPath("$.agents[0].latencyP95Ms") { value(4200) }
            jsonPath("$.alerts[0]") { exists() }
        }
        verify { messages.summary(Instant.parse("2026-11-06T18:00:00Z")) }
    }

    @Test
    fun summaryRejectsOutOfRangeHours() {
        mvc.get("/api/agents/summary?sinceHours=0").andExpect { status { isBadRequest() } }
        mvc.get("/api/agents/summary?sinceHours=721").andExpect { status { isBadRequest() } }
        verify(exactly = 0) { messages.summary(any()) }
    }

    @Test
    fun messagesPassFilterAndAttachNames() {
        every { messages.recent(any(), any()) } returns listOf(message(opinionId, AgentKindView.TRADE_OPINION, "buy"))
        mvc.get("/api/agents/messages?agent=trade_opinion&market=kr&symbol=005930&limit=20").andExpect {
            status { isOk() }
            jsonPath("$[0].id") { value(opinionId.toString()) }
            jsonPath("$[0].agent") { value("TRADE_OPINION") }
            jsonPath("$[0].symbol") { value("005930") }
            jsonPath("$[0].name") { value("삼성전자") }
            jsonPath("$[0].promptVersion") { value("opinion-v1") }
            jsonPath("$[0].probability") { value(0.84) }
            jsonPath("$[0].details.basis[0]") { value("news") }
        }
        verify { messages.recent(AgentMessageFilter(AgentKindView.TRADE_OPINION, Symbol("005930"), Market.KR), 20) }
    }

    @Test
    fun messagesRejectBadParams() {
        mvc.get("/api/agents/messages?limit=201").andExpect { status { isBadRequest() } }
        mvc.get("/api/agents/messages?limit=0").andExpect { status { isBadRequest() } }
        mvc.get("/api/agents/messages?agent=BOT").andExpect { status { isBadRequest() } }
        mvc.get("/api/agents/messages?market=JP").andExpect { status { isBadRequest() } }
        mvc.get("/api/agents/messages?symbol=%24%24").andExpect { status { isBadRequest() } }
        verify(exactly = 0) { messages.recent(any(), any()) }
    }

    @Test
    fun flowResolvesInputsDownToArticlesAndUpToOrders() {
        val opinion = message(opinionId, AgentKindView.TRADE_OPINION, "buy")
        val mood = message(moodId, AgentKindView.MARKET_MOOD, "risk_on", symbol = null)
        every { messages.byIds(listOf(opinionId)) } returns listOf(opinion)
        every { messages.inputs(opinionId) } returns
            listOf(
                AgentInputView(InputKindView.TRIGGER_CLUSTER, clusterId.toString()),
                AgentInputView(InputKindView.JUDGMENT, judgmentId.toString()),
                AgentInputView(InputKindView.MESSAGE, moodId.toString()),
            )
        every { messages.byIds(listOf(moodId)) } returns listOf(mood)
        every { messages.usingInput(InputKindView.MESSAGE, opinionId.toString()) } returns emptyList()
        every { judgments.byIds(listOf(judgmentId)) } returns
            listOf(
                JudgmentView(
                    judgmentId,
                    articleId,
                    Symbol("005930"),
                    Market.KR,
                    "jev",
                    VerdictView.POSITIVE,
                    BigDecimal("0.86"),
                    false,
                    "수주",
                    now.minusSeconds(3600),
                    now.minusSeconds(3500),
                    false,
                    false,
                    "jev-impact-v1",
                ),
            )
        every { clusters.clusters(listOf(clusterId)) } returns
            listOf(
                EventClusterView(
                    clusterId,
                    Market.KR,
                    Symbol("005930"),
                    ClusterKindView.NEWS,
                    articleId,
                    now.minusSeconds(3600),
                    false,
                    null,
                    "cluster-v2",
                    now,
                    2,
                ),
            )
        every { articles.byIds(listOf(articleId)) } returns
            listOf(
                ArticleView(
                    articleId,
                    "삼성전자, 대형 수주",
                    "요약",
                    "https://example.com/a",
                    SourceTypeView.NAVER_NEWS,
                    "연합뉴스",
                    now.minusSeconds(3600),
                    setOf(Symbol("005930")),
                    Market.KR,
                    LanguageView.KO,
                    false,
                    TargetPriorityView.WATCHLIST,
                ),
            )
        every { trading.orders(500, any()) } returns
            listOf(order("o-1", listOf(opinionId.toString(), moodId.toString())), order("o-2", listOf("other")))

        mvc.get("/api/agents/messages/$opinionId/flow").andExpect {
            status { isOk() }
            jsonPath("$.message.id") { value(opinionId.toString()) }
            jsonPath("$.inputs.length()") { value(3) }
            jsonPath("$.upstream[0].agent") { value("MARKET_MOOD") }
            jsonPath("$.downstream.length()") { value(0) }
            jsonPath("$.judgments[0].modelId") { value("jev") }
            jsonPath("$.judgments[0].promptVersion") { value("jev-impact-v1") }
            jsonPath("$.judgments[0].label") { value("호재") }
            jsonPath("$.clusters[0].trigger") { value(true) }
            jsonPath("$.articles[0].title") { value("삼성전자, 대형 수주") }
            jsonPath("$.articles[0].url") { value("https://example.com/a") }
            jsonPath("$.orders.length()") { value(1) }
            jsonPath("$.orders[0].id") { value("o-1") }
            jsonPath("$.ordersScanned") { value(2) }
        }
    }

    @Test
    fun flowShowsADeliberationAsOneChainWithTheOneShotOpinion() {
        val deliberationId = UUID.fromString("00000000-0000-0000-0000-0000000000e1")
        val draftId = UUID.fromString("00000000-0000-0000-0000-0000000000e2")
        val reviewId = UUID.fromString("00000000-0000-0000-0000-0000000000e3")
        val finalId = UUID.fromString("00000000-0000-0000-0000-0000000000e4")
        val followUp = mapOf("request" to "LONGER_CHART", "status" to "done", "skipped" to emptyList<String>())
        val draft =
            message(draftId, AgentKindView.TRADE_OPINION, "buy")
                .copy(promptVersion = "opinion-v3", deliberationId = deliberationId, step = DeliberationStepView.DRAFT)
        val review =
            message(reviewId, AgentKindView.OPINION_REVIEW, "challenge")
                .copy(
                    promptVersion = "review-v1",
                    triggerClusterId = clusterId,
                    deliberationId = deliberationId,
                    step = DeliberationStepView.REVIEW,
                )
        val final =
            message(finalId, AgentKindView.TRADE_OPINION, "buy").copy(
                promptVersion = "opinion-v3",
                deliberationId = deliberationId,
                step = DeliberationStepView.FINAL,
                stepInput = mapOf("followUp" to followUp, "draft" to mapOf("action" to "buy")),
            )
        val oneShot = message(opinionId, AgentKindView.TRADE_OPINION, "buy").copy(promptVersion = "opinion-v2")
        every { messages.byIds(listOf(finalId)) } returns listOf(final)
        every { messages.byIds(emptyList()) } returns emptyList()
        every { messages.inputs(finalId) } returns listOf(AgentInputView(InputKindView.REPLY_TO, reviewId.toString()))
        every { messages.usingInput(InputKindView.MESSAGE, finalId.toString()) } returns emptyList()
        every { judgments.byIds(any()) } returns emptyList()
        every { clusters.clusters(any()) } returns emptyList()
        every { trading.orders(500, any()) } returns emptyList()
        every { messages.deliberation(deliberationId) } returns listOf(draft, review, final)
        every { messages.byTriggerCluster(clusterId) } returns listOf(oneShot, draft, review, final)

        mvc.get("/api/agents/messages/$finalId/flow").andExpect {
            status { isOk() }
            jsonPath("$.message.step") { value("FINAL") }
            jsonPath("$.deliberation.id") { value(deliberationId.toString()) }
            jsonPath("$.deliberation.complete") { value(true) }
            jsonPath("$.deliberation.steps.length()") { value(3) }
            jsonPath("$.deliberation.steps[1].agent") { value("OPINION_REVIEW") }
            jsonPath("$.deliberation.steps[1].promptVersion") { value("review-v1") }
            jsonPath("$.deliberation.followUp.request") { value("LONGER_CHART") }
            jsonPath("$.deliberation.oneShot.id") { value(opinionId.toString()) }
            jsonPath("$.deliberation.oneShot.promptVersion") { value("opinion-v2") }
        }
    }

    @Test
    fun flowRejectsBadIdAndReportsMissing() {
        mvc.get("/api/agents/messages/not-a-uuid/flow").andExpect { status { isBadRequest() } }
        every { messages.byIds(any()) } returns emptyList()
        mvc.get("/api/agents/messages/$opinionId/flow").andExpect { status { isNotFound() } }
    }

    @Test
    fun accuracyPassesThrough() {
        every { accuracy.accuracy() } returns
            AgentAccuracyView(
                listOf(
                    AgentAccuracyRowView("MARKET_MOOD", "combined", "ollama:qwen3:30b", "mood-v1", 1, 10, 6, BigDecimal("0.6"), 2, 0, null),
                ),
                listOf(MoodBaselineView("KR", 12, 7, BigDecimal("0.5833"))),
                null,
                emptyList(),
                emptyList(),
                listOf("판정은 기사 발행 시각의 가격으로 잽니다"),
            )
        mvc.get("/api/agents/accuracy").andExpect {
            status { isOk() }
            jsonPath("$.rows[0].variant") { value("combined") }
            jsonPath("$.moodBaseline[0].upRate") { value(0.5833) }
            jsonPath("$.notes[0]") { exists() }
        }
    }
}
