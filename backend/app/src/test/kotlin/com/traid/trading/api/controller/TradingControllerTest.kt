package com.traid.trading.api.controller

import com.traid.common.Market
import com.traid.support.web.ApiTestBeans
import com.traid.support.web.assembler.OverviewAssembler
import com.traid.trading.command.application.BacktestBusy
import com.traid.trading.command.application.BacktestRequestInvalid
import com.traid.trading.command.application.BacktestTimedOut
import com.traid.trading.command.application.BacktestUseCase
import com.traid.trading.command.application.KillSwitchUseCase
import com.traid.trading.query.BacktestSummaryView
import com.traid.trading.query.GoLiveCriterionView
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.GoLiveGateView
import com.traid.trading.query.LimitsUsageView
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.TradingQuery
import com.traid.trading.query.TradingStatusView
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
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

@TestConfiguration
class TradingTestBeans {
    @Bean fun tradingQuery(): TradingQuery = mockk()

    @Bean fun killSwitchService(): KillSwitchUseCase = mockk(relaxed = true)

    @Bean fun backtestService(): BacktestUseCase = mockk()

    @Bean fun goLiveGate(): GoLiveGateQuery = mockk()

    @Bean fun overviewAssembler(): OverviewAssembler = mockk()
}

@WebMvcTest(controllers = [TradingController::class])
@Import(ApiTestBeans::class, TradingTestBeans::class)
class TradingControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var query: TradingQuery

    @Autowired lateinit var kill: KillSwitchUseCase

    @Autowired lateinit var backtests: BacktestUseCase

    @Autowired lateinit var gate: GoLiveGateQuery

    @Autowired lateinit var names: OverviewAssembler

    private val at = Instant.parse("2026-11-19T01:00:00Z")

    private fun status(level: String = "NONE") =
        TradingStatusView(
            "PAPER",
            at,
            4,
            true,
            level,
            level != "NONE",
            if (level == "NONE") null else "db",
            null,
            level,
            null,
            "v1",
            "abc",
            mapOf("quotes" to false),
            true,
            null,
            at,
            "kill=NONE",
            listOf("UNKNOWN order o-1 (005930) is unresolved"),
        )

    @BeforeEach
    fun reset() {
        clearAllMocks()
        every { query.status() } returns status()
        every { names.namesOf(any()) } returns emptyMap()
    }

    private fun summary() =
        BacktestSummaryView(
            at,
            "v1",
            LocalDate.of(2026, 10, 1),
            LocalDate.of(2026, 11, 1),
            0,
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            null,
            emptyList(),
            emptyList(),
            true,
            true,
            "PRICE-ONLY",
            0,
            emptyMap(),
            emptyList(),
            emptyList(),
        )

    @Test
    fun statusExposesModeHeartbeatKillSwitchRulesStaleFlagsAndAlerts() {
        mvc.get("/api/trading/status").andExpect {
            status { isOk() }
            jsonPath("$.mode") { value("PAPER") }
            jsonPath("$.heartbeatAgeSeconds") { value(4) }
            jsonPath("$.engineAlive") { value(true) }
            jsonPath("$.killLevel") { value("NONE") }
            jsonPath("$.rulesVersion") { value("v1") }
            jsonPath("$.staleInputs.quotes") { value(false) }
            jsonPath("$.tossConfigured") { value(true) }
            jsonPath("$.alerts[0]") { value("UNKNOWN order o-1 (005930) is unresolved") }
        }
    }

    @Test
    fun limitsAndEmptyListsAreServed() {
        every { query.limitsToday(any()) } returns
            LimitsUsageView(
                PaperBookView.RULES,
                LocalDate.of(2026, 11, 19),
                2,
                10,
                BigDecimal("-100"),
                BigDecimal("30000"),
                1,
                5,
                BigDecimal("500000"),
                false,
            )
        every { query.positions(any()) } returns emptyList()
        every { query.closedTrades(any()) } returns emptyList()
        every { query.orders(50, any()) } returns emptyList()
        mvc.get("/api/trading/limits").andExpect {
            status { isOk() }
            jsonPath("$.ordersToday") { value(2) }
            jsonPath("$.maxHoldings") { value(5) }
        }
        mvc.get("/api/trading/positions").andExpect { status { isOk() } }
        mvc.get("/api/trading/closed-trades").andExpect { status { isOk() } }
        mvc.get("/api/trading/orders").andExpect { status { isOk() } }
        verify { query.orders(50, any()) }
    }

    @Test
    fun ordersLimitIsBounded() {
        mvc.get("/api/trading/orders?limit=0").andExpect { status { isBadRequest() } }
        mvc.get("/api/trading/orders?limit=201").andExpect { status { isBadRequest() } }
        every { query.orders(200, any()) } returns emptyList()
        mvc.get("/api/trading/orders?limit=200").andExpect { status { isOk() } }
    }

    private fun kill(body: String) =
        mvc.post("/api/trading/kill-switch") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    @Test
    fun pauseEntriesAndHaltDoNotNeedConfirmation() {
        kill("""{"action":"PAUSE_ENTRIES"}""").andExpect { status { isOk() } }
        verify { kill.pauseEntries(any()) }
        kill("""{"action":"HALT"}""").andExpect { status { isOk() } }
        verify { kill.halt(any()) }
    }

    @Test
    fun resumeNeedsConfirmTrue() {
        kill("""{"action":"RESUME"}""").andExpect { status { isBadRequest() } }
        kill("""{"action":"RESUME","confirm":false}""").andExpect { status { isBadRequest() } }
        verify(exactly = 0) { kill.resume() }
        kill("""{"action":"RESUME","confirm":true}""").andExpect { status { isOk() } }
        verify(exactly = 1) { kill.resume() }
    }

    @Test
    fun unknownKillSwitchActionsAreRefused() {
        kill("""{"action":"SELL_ALL"}""").andExpect { status { isBadRequest() } }
        kill("""{}""").andExpect { status { isBadRequest() } }
        verify(exactly = 0) { kill.halt(any()) }
    }

    private fun backtest(body: String) =
        mvc.post("/api/trading/backtests") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    @Test
    fun aBacktestRunsAndReturnsTheStoredSummaryWithThePriceOnlyFlag() {
        every { backtests.run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1), true) } returns mockk()
        every { query.latestBacktest() } returns summary()
        backtest("""{"from":"2026-10-01","to":"2026-11-01","priceOnly":true}""").andExpect {
            status { isOk() }
            jsonPath("$.priceOnly") { value(true) }
            jsonPath("$.note") { value("PRICE-ONLY") }
            jsonPath("$.optimistic") { value(true) }
        }
        verify { backtests.run(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1), true) }
    }

    @Test
    fun aBacktestVariantPassesThePathsAndThePolicyAndEchoesThem() {
        val day1 = LocalDate.of(2026, 10, 1)
        val day2 = LocalDate.of(2026, 11, 1)
        every { backtests.run(day1, day2, true, emptyList(), listOf("entry.breakout"), "LEVEL") } returns mockk()
        every { query.latestBacktest() } returns summary().copy(entryPaths = listOf("entry.breakout"), exitPolicy = "LEVEL")
        backtest("""{"from":"2026-10-01","to":"2026-11-01","priceOnly":true,"entryPaths":["entry.breakout"],"exitPolicy":"LEVEL"}""")
            .andExpect {
                status { isOk() }
                jsonPath("$.entryPaths[0]") { value("entry.breakout") }
                jsonPath("$.exitPolicy") { value("LEVEL") }
            }
        verify { backtests.run(day1, day2, true, emptyList(), listOf("entry.breakout"), "LEVEL") }
        every { backtests.run(any(), any(), any(), any(), any(), any()) } throws BacktestRequestInvalid("알 수 없는 진입 경로입니다: x")
        backtest("""{"from":"2026-10-01","to":"2026-11-01","entryPaths":["x"]}""").andExpect { status { isBadRequest() } }
        backtest("""{"from":"2026-10-01","to":"2026-11-01","entryPaths":[]}""").andExpect { status { isBadRequest() } }
    }

    @Test
    fun aBacktestVariantPassesTheChartFilterSwitchAndTheReboundPathAndEchoesThem() {
        val day1 = LocalDate.of(2026, 10, 1)
        val day2 = LocalDate.of(2026, 11, 1)
        every { backtests.run(day1, day2, true, emptyList(), listOf("entry.judgment_sma"), "FIXED", true) } returns mockk()
        every { query.latestBacktest() } returns
            summary().copy(entryPaths = listOf("entry.judgment_sma"), exitPolicy = "FIXED", chartFilter = true)
        backtest(
            """{"from":"2026-10-01","to":"2026-11-01","priceOnly":true,"entryPaths":["entry.judgment_sma"],"exitPolicy":"FIXED","chartFilter":true}""",
        ).andExpect {
            status { isOk() }
            jsonPath("$.chartFilter") { value(true) }
        }
        verify { backtests.run(day1, day2, true, emptyList(), listOf("entry.judgment_sma"), "FIXED", true) }
        every { backtests.run(day1, day2, true, emptyList(), listOf("entry.rebound"), null, null) } returns mockk()
        every { query.latestBacktest() } returns summary().copy(entryPaths = listOf("entry.rebound"), exitPolicy = "LEVEL")
        backtest("""{"from":"2026-10-01","to":"2026-11-01","priceOnly":true,"entryPaths":["entry.rebound"]}""").andExpect {
            status { isOk() }
            jsonPath("$.entryPaths[0]") { value("entry.rebound") }
            jsonPath("$.chartFilter") { value(false) }
        }
        verify { backtests.run(day1, day2, true, emptyList(), listOf("entry.rebound"), null, null) }
        every { backtests.run(any(), any(), any(), any(), any(), any(), any()) } throws BacktestRequestInvalid("차트 거름망은 판정 경로에만 걸립니다")
        backtest("""{"from":"2026-10-01","to":"2026-11-01","entryPaths":["entry.rebound"],"chartFilter":true}""")
            .andExpect { status { isBadRequest() } }
    }

    @Test
    fun backtestFailuresMapToStatusCodes() {
        val body = """{"from":"2026-10-01","to":"2026-11-01"}"""
        every { backtests.run(any(), any(), any()) } throws BacktestRequestInvalid("range is limited to 120 days")
        backtest(body).andExpect { status { isBadRequest() } }
        every { backtests.run(any(), any(), any()) } throws BacktestBusy()
        backtest(body).andExpect { status { isConflict() } }
        every { backtests.run(any(), any(), any()) } throws BacktestTimedOut(java.time.Duration.ofSeconds(90))
        backtest(body).andExpect { status { isServiceUnavailable() } }
        every { backtests.run(any(), any(), any()) } throws IllegalStateException("Toss credentials are not configured")
        backtest(body).andExpect { status { isServiceUnavailable() } }
        backtest("""{"to":"2026-11-01"}""").andExpect { status { isBadRequest() } }
    }

    @Test
    fun latestBacktestIsOkWithJsonNullUntilOneHasRun() {
        every { query.latestBacktest() } returns null
        mvc.get("/api/trading/backtests/latest").andExpect {
            status { isOk() }
            content { string("null") }
        }
        every { query.latestBacktest() } returns summary()
        mvc.get("/api/trading/backtests/latest").andExpect {
            status { isOk() }
            jsonPath("$.ruleSetVersion") { value("v1") }
            jsonPath("$.trades") { isArray() }
            jsonPath("$.equityCurve") { isArray() }
        }
    }

    @Test
    fun positionsAndOrdersCarryTheResolvedName() {
        val pos =
            com.traid.trading.query
                .PositionView(PaperBookView.RULES, "005930", Market.KR, 1, BigDecimal("100"), null, null, at, "entry.judgment_sma", null)
        every { query.positions(any()) } returns listOf(pos)
        every { query.orders(50, any()) } returns emptyList()
        every { names.namesOf(any()) } returns mapOf(com.traid.common.Symbol("005930") to "삼성전자")
        mvc.get("/api/trading/positions").andExpect {
            status { isOk() }
            jsonPath("$[0].name") { value("삼성전자") }
        }
    }

    @Test
    fun theBookParameterDefaultsToRulesAndSelectsTheTeamBook() {
        val team =
            com.traid.trading.query
                .PositionView(PaperBookView.TEAM, "000660", Market.KR, 1, BigDecimal("100"), null, null, at, "team", null)
        every { query.positions(PaperBookView.RULES) } returns emptyList()
        every { query.positions(PaperBookView.TEAM) } returns listOf(team)
        every { query.orders(50, any()) } returns emptyList()
        every { query.closedTrades(any()) } returns emptyList()
        every { query.limitsToday(any()) } returns
            LimitsUsageView(
                PaperBookView.TEAM,
                LocalDate.of(2026, 11, 19),
                0,
                10,
                BigDecimal.ZERO,
                BigDecimal("30000"),
                1,
                5,
                BigDecimal("500000"),
                false,
            )

        mvc.get("/api/trading/positions").andExpect { status { isOk() } }
        verify { query.positions(PaperBookView.RULES) }
        mvc.get("/api/trading/positions?book=TEAM").andExpect {
            status { isOk() }
            jsonPath("$[0].book") { value("TEAM") }
            jsonPath("$[0].symbol") { value("000660") }
        }
        mvc.get("/api/trading/orders").andExpect { status { isOk() } }
        verify { query.orders(50, PaperBookView.RULES) }
        mvc.get("/api/trading/orders?book=team").andExpect { status { isOk() } }
        verify { query.orders(50, PaperBookView.TEAM) }
        mvc.get("/api/trading/closed-trades?book=TEAM").andExpect { status { isOk() } }
        verify { query.closedTrades(PaperBookView.TEAM) }
        mvc.get("/api/trading/limits?book=TEAM").andExpect {
            status { isOk() }
            jsonPath("$.book") { value("TEAM") }
        }
        verify { query.limitsToday(PaperBookView.TEAM) }
        for (path in listOf("positions", "orders", "closed-trades", "limits")) {
            mvc.get("/api/trading/$path?book=OTHER").andExpect { status { isBadRequest() } }
        }
    }

    @Test
    fun goLiveGateIsServedAsOneEntryPerCriterion() {
        every { gate.gate() } returns
            GoLiveGateView(
                listOf(
                    GoLiveCriterionView("paper_days", "Paper trading days", BigDecimal(3), BigDecimal(28), "days", false, "first order"),
                ),
                false,
            )
        mvc.get("/api/trading/go-live-gate").andExpect {
            status { isOk() }
            jsonPath("$.criteria[0].id") { value("paper_days") }
            jsonPath("$.criteria[0].current") { value(3) }
            jsonPath("$.criteria[0].target") { value(28) }
            jsonPath("$.criteria[0].unit") { value("days") }
            jsonPath("$.criteria[0].met") { value(false) }
            jsonPath("$.criteria[0].note") { value("first order") }
            jsonPath("$.allMet") { value(false) }
        }
        assert(Market.KR.name == "KR")
    }
}
