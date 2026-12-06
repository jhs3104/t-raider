package com.traid.trading.api.controller

import com.traid.common.Market
import com.traid.support.web.ApiTestBeans
import com.traid.trading.command.application.BacktestBusy
import com.traid.trading.command.application.BacktestRequestInvalid
import com.traid.trading.command.application.BacktestTimedOut
import com.traid.trading.command.application.CountDisclosureSignalsUseCase
import com.traid.trading.command.application.DisclosureHistoryUnavailable
import com.traid.trading.command.application.RollingBacktestUseCase
import com.traid.trading.command.application.ScoreChartSignalsUseCase
import com.traid.trading.command.application.ScoreDisclosureSignalsUseCase
import com.traid.trading.query.DisclosureCountView
import com.traid.trading.query.DisclosureFetchFailureView
import com.traid.trading.query.DisclosureGroupCountView
import com.traid.trading.query.DisclosureKindScoreView
import com.traid.trading.query.DisclosureNameCountView
import com.traid.trading.query.DisclosureScoreView
import com.traid.trading.query.MeasurementQuery
import com.traid.trading.query.RollingBacktestView
import com.traid.trading.query.RollingRunView
import com.traid.trading.query.RollingWindowView
import com.traid.trading.query.ScoredDisclosureView
import com.traid.trading.query.ScoredSignalView
import com.traid.trading.query.SignalKindScoreView
import com.traid.trading.query.SignalScoreView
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
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

@TestConfiguration
class MeasurementTestBeans {
    @Bean fun scoreChartSignals(): ScoreChartSignalsUseCase = mockk()

    @Bean fun rollingBacktests(): RollingBacktestUseCase = mockk()

    @Bean fun measurementQuery(): MeasurementQuery = mockk()

    @Bean fun countDisclosureSignals(): CountDisclosureSignalsUseCase = mockk()

    @Bean fun scoreDisclosureSignals(): ScoreDisclosureSignalsUseCase = mockk()
}

@WebMvcTest(controllers = [BacktestMeasurementController::class])
@Import(ApiTestBeans::class, MeasurementTestBeans::class)
class BacktestMeasurementControllerTest {
    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var scores: ScoreChartSignalsUseCase

    @Autowired lateinit var rolling: RollingBacktestUseCase

    @Autowired lateinit var query: MeasurementQuery

    @Autowired lateinit var disclosures: CountDisclosureSignalsUseCase

    @Autowired lateinit var disclosureScores: ScoreDisclosureSignalsUseCase

    private val at = Instant.parse("2026-12-03T01:00:00Z")
    private val from = LocalDate.of(2024, 12, 3)
    private val to = LocalDate.of(2026, 12, 3)

    @BeforeEach
    fun reset() = clearAllMocks()

    private fun scoreView() =
        SignalScoreView(
            at,
            "v1",
            from,
            to,
            200,
            listOf(
                SignalKindScoreView(
                    "BREAKOUT",
                    "entry.breakout",
                    true,
                    1,
                    1,
                    BigDecimal("0.4"),
                    null,
                    null,
                    BigDecimal("0.4"),
                    null,
                    300,
                    false,
                    4,
                    1,
                    mapOf("not_enough_room" to 1),
                    1,
                    mapOf("market_trend_down" to 2),
                    2,
                    1,
                    0,
                    mapOf("exit.level_target" to 1),
                    listOf(
                        ScoredSignalView(
                            "005930",
                            Market.KR,
                            LocalDate.of(2026, 3, 2),
                            LocalDate.of(2026, 3, 3),
                            BigDecimal("10000"),
                            BigDecimal("9400"),
                            BigDecimal("11000"),
                            LocalDate.of(2026, 3, 5),
                            "CLOSE",
                            BigDecimal("11050"),
                            "exit.level_target",
                            2,
                            BigDecimal("10.2"),
                            BigDecimal("9.8"),
                            BigDecimal("0.4"),
                        ),
                    ),
                    false,
                ),
            ),
            mapOf("KR" to 640, "US" to 0),
            mapOf("US" to "IllegalStateException"),
            "price only",
        )

    private fun rollingView() =
        RollingBacktestView(
            at,
            "v1",
            from,
            to,
            listOf("entry.breakout"),
            mapOf("entry.breakout" to "LEVEL"),
            false,
            120,
            5,
            listOf(
                RollingRunView(
                    true,
                    1,
                    1,
                    BigDecimal("1000"),
                    BigDecimal("20000"),
                    BigDecimal("150000"),
                    true,
                    true,
                    true,
                    true,
                    listOf(RollingWindowView(from, from.plusDays(119), 3, BigDecimal("1000"), BigDecimal("20000"), BigDecimal("0.6667"))),
                ),
            ),
            mapOf("KR" to 640),
            emptyMap(),
            "price only",
        )

    private fun post(
        path: String,
        body: String,
    ) = mvc.post(path) {
        contentType = MediaType.APPLICATION_JSON
        content = body
    }

    @Test
    fun signalScoringRunsWithOrWithoutARangeAndReturnsTheStoredResult() {
        every { scores.run(any(), any()) } returns mockk()
        every { query.latestSignalScore() } returns scoreView()
        post("/api/trading/backtests/signal-scores", "{}").andExpect {
            status { isOk() }
            jsonPath("$.kinds[0].kind") { value("BREAKOUT") }
            jsonPath("$.kinds[0].marketTrendGate") { value(true) }
            jsonPath("$.kinds[0].trendGateBlocked.market_trend_down") { value(2) }
            jsonPath("$.kinds[0].trendGateBlockedTotal") { value(2) }
            jsonPath("$.indexBars.KR") { value(640) }
            jsonPath("$.indexErrors.US") { value("IllegalStateException") }
            jsonPath("$.kinds[0].minSignals") { value(300) }
            jsonPath("$.kinds[0].passed") { value(false) }
            jsonPath("$.kinds[0].overlapping") { value(1) }
            jsonPath("$.kinds[0].notEnteredTotal") { value(1) }
            jsonPath("$.kinds[0].scoredTruncated") { value(false) }
            jsonPath("$.kinds[0].scored[0].excessOverMembersPct") { value(0.4) }
        }
        verify { scores.run(null, null) }
        post("/api/trading/backtests/signal-scores", """{"from":"2025-01-01","to":"2026-11-30"}""").andExpect { status { isOk() } }
        verify { scores.run(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 11, 30)) }
        mvc.get("/api/trading/backtests/signal-scores/latest").andExpect {
            status { isOk() }
            jsonPath("$.targets") { value(200) }
        }
    }

    @Test
    fun rollingRunsWithTheChosenPathsAndReturnsTheStoredResult() {
        every { rolling.run(any(), any(), any(), any(), any(), any()) } returns mockk()
        every { query.latestRollingBacktest() } returns rollingView()
        post("/api/trading/backtests/rolling", """{"entryPaths":["entry.breakout"],"exitPolicy":"LEVEL"}""").andExpect {
            status { isOk() }
            jsonPath("$.runs[0].marketTrendGate") { value(true) }
            jsonPath("$.runs[0].passed") { value(true) }
            jsonPath("$.runs[0].windows[0].tradeCount") { value(3) }
            jsonPath("$.runs[0].drawdownLimitKrw") { value(150000) }
            jsonPath("$.indexBars.KR") { value(640) }
            jsonPath("$.indexErrors") { isEmpty() }
        }
        verify { rolling.run(null, null, listOf("entry.breakout"), "LEVEL", null, null) }
        post("/api/trading/backtests/rolling", """{"entryPaths":["entry.pullback"],"marketTrendGate":true}""").andExpect {
            status { isOk() }
        }
        verify { rolling.run(null, null, listOf("entry.pullback"), null, null, true) }
    }

    @Test
    fun nothingStoredYetIsNull() {
        every { query.latestSignalScore() } returns null
        every { query.latestRollingBacktest() } returns null
        mvc.get("/api/trading/backtests/signal-scores/latest").andExpect {
            status { isOk() }
            content { string("null") }
        }
        mvc.get("/api/trading/backtests/rolling/latest").andExpect {
            status { isOk() }
            content { string("null") }
        }
    }

    @Test
    fun busyBadAndSlowRunsMapToTheSameStatusesAsTheBacktest() {
        every { scores.run(any(), any()) } throws BacktestBusy()
        post("/api/trading/backtests/signal-scores", "{}").andExpect { status { isConflict() } }
        every { scores.run(any(), any()) } throws BacktestRequestInvalid("range is limited to 1098 days")
        post("/api/trading/backtests/signal-scores", "{}").andExpect { status { isBadRequest() } }
        every { rolling.run(any(), any(), any(), any(), any(), any()) } throws BacktestTimedOut(Duration.ofMinutes(30))
        post("/api/trading/backtests/rolling", "{}").andExpect { status { isServiceUnavailable() } }
        every { rolling.run(any(), any(), any(), any(), any(), any()) } throws IllegalStateException("Toss credentials are not configured")
        post("/api/trading/backtests/rolling", "{}").andExpect { status { isServiceUnavailable() } }
    }

    private fun disclosureView() =
        DisclosureCountView(
            ranAt = at,
            ruleSetVersion = "v1",
            from = LocalDate.of(2023, 12, 4),
            to = LocalDate.of(2026, 12, 4),
            complete = false,
            calls = 9000,
            windowsPlanned = 13,
            windowsFetched = 12,
            rows = 880000,
            stored = 4000,
            failures = listOf(DisclosureFetchFailureView(LocalDate.of(2026, 9, 4), LocalDate.of(2026, 12, 3), 42, "status=020")),
            groups =
                listOf(
                    DisclosureGroupCountView(
                        "INDEX_MEMBERS_KR",
                        200,
                        mapOf("SHAREHOLDER_RETURN" to 310, "SUPPLY_CONTRACT" to 120, "DILUTION" to 15),
                        mapOf("SHAREHOLDER_RETURN" to mapOf(2024 to 100, 2025 to 210)),
                    ),
                    DisclosureGroupCountView("KOSPI", null, mapOf("SHAREHOLDER_RETURN" to 900), emptyMap()),
                ),
            names =
                listOf(
                    DisclosureNameCountView("주식소각결정", 400, 12, "SHAREHOLDER_RETURN"),
                    DisclosureNameCountView("자기주식취득결과보고서", 300, 0, null),
                ),
            namesTruncated = false,
            nameKeywords = listOf("자기주식", "소각", "공급계약", "유상증자", "사채"),
            note = "counts only",
        )

    @Test
    fun disclosureCountRunsWithOrWithoutARangeAndReturnsTheStoredResult() {
        every { disclosures.run(any(), any()) } returns mockk()
        every { query.latestDisclosureCount() } returns disclosureView()
        post("/api/trading/backtests/disclosure-counts", "{}").andExpect {
            status { isOk() }
            jsonPath("$.complete") { value(false) }
            jsonPath("$.calls") { value(9000) }
            jsonPath("$.windowsFetched") { value(12) }
            jsonPath("$.failures[0].windowFrom") { value("2026-09-04") }
            jsonPath("$.failures[0].page") { value(42) }
            jsonPath("$.groups[0].group") { value("INDEX_MEMBERS_KR") }
            jsonPath("$.groups[0].symbols") { value(200) }
            jsonPath("$.groups[0].counts.SHAREHOLDER_RETURN") { value(310) }
            jsonPath("$.groups[0].byYear.SHAREHOLDER_RETURN['2025']") { value(210) }
            jsonPath("$.groups[1].symbols") { value(null) }
            jsonPath("$.names[0].name") { value("주식소각결정") }
            jsonPath("$.names[0].tagged") { value(12) }
            jsonPath("$.names[1].kind") { value(null) }
            jsonPath("$.nameKeywords[4]") { value("사채") }
        }
        verify { disclosures.run(null, null) }
        post("/api/trading/backtests/disclosure-counts", """{"from":"2024-12-04","to":"2026-12-03"}""").andExpect { status { isOk() } }
        verify { disclosures.run(LocalDate.of(2024, 12, 4), LocalDate.of(2026, 12, 3)) }
        mvc.get("/api/trading/backtests/disclosure-counts/latest").andExpect {
            status { isOk() }
            jsonPath("$.stored") { value(4000) }
        }
        every { query.latestDisclosureCount() } returns null
        mvc.get("/api/trading/backtests/disclosure-counts/latest").andExpect {
            status { isOk() }
            content { string("null") }
        }
    }

    @Test
    fun disclosureCountWithoutADartKeyIsAClearConflict() {
        every { disclosures.run(any(), any()) } throws DisclosureHistoryUnavailable()
        post("/api/trading/backtests/disclosure-counts", "{}").andExpect {
            status { isConflict() }
            jsonPath("$.error") { value(org.hamcrest.Matchers.containsString("DART_API_KEY")) }
        }
        every { disclosures.run(any(), any()) } throws BacktestBusy()
        post("/api/trading/backtests/disclosure-counts", "{}").andExpect { status { isConflict() } }
        every { disclosures.run(any(), any()) } throws BacktestRequestInvalid("range is limited to 1098 days")
        post("/api/trading/backtests/disclosure-counts", "{}").andExpect { status { isBadRequest() } }
        every { disclosures.run(any(), any()) } throws BacktestTimedOut(Duration.ofHours(3))
        post("/api/trading/backtests/disclosure-counts", "{}").andExpect { status { isServiceUnavailable() } }
    }

    private fun disclosureScoreView() =
        DisclosureScoreView(
            ranAt = at,
            ruleSetVersion = "v1",
            kindRuleVersion = "disclosure-kinds-v2",
            from = LocalDate.of(2023, 12, 4),
            to = LocalDate.of(2026, 12, 4),
            targets = 201,
            targetsWithBars = 199,
            disclosures = 1700,
            outsideTargets = 20,
            kinds =
                listOf(
                    DisclosureKindScoreView(
                        kind = "SUPPLY_CONTRACT",
                        use = "ENTRY",
                        minSignals = 300,
                        confidencePct = "97.5",
                        bothHalves = true,
                        checks = mapOf("signals" to true, "mean" to true, "ci" to false, "halves" to true),
                        passed = false,
                        signals = 800,
                        days = 500,
                        meanExcessOverMembersPct = BigDecimal("0.2"),
                        ci95LowerPct = BigDecimal("0.01"),
                        ci95UpperPct = BigDecimal("0.39"),
                        ci975LowerPct = BigDecimal("-0.02"),
                        ci975UpperPct = BigDecimal("0.42"),
                        firstHalfMeanPct = BigDecimal("0.1"),
                        secondHalfMeanPct = BigDecimal("0.3"),
                        detected = 1100,
                        overlapping = 250,
                        unfinished = 40,
                        withoutBars = 10,
                        entryMissing = 3,
                        unscored = 0,
                        exits = mapOf("MAX_HOLDING" to 600, "STOP_LOSS" to 200),
                        scored =
                            listOf(
                                ScoredDisclosureView(
                                    "20261103000123",
                                    "005930",
                                    LocalDate.of(2026, 11, 3),
                                    LocalDate.of(2026, 11, 4),
                                    BigDecimal("70000"),
                                    BigDecimal("66500"),
                                    LocalDate.of(2026, 12, 2),
                                    "CLOSE",
                                    BigDecimal("72000"),
                                    "MAX_HOLDING",
                                    20,
                                    BigDecimal("2.557"),
                                    BigDecimal("1.0"),
                                    BigDecimal("1.557"),
                                ),
                            ),
                        scoredTruncated = true,
                    ),
                ),
            note = "disclosure scoring",
        )

    @Test
    fun disclosureScoringRunsWithOrWithoutARangeAndReturnsTheStoredResult() {
        every { disclosureScores.run(any(), any()) } returns mockk()
        every { query.latestDisclosureScore() } returns disclosureScoreView()
        post("/api/trading/backtests/disclosure-scores", "{}").andExpect {
            status { isOk() }
            jsonPath("$.kindRuleVersion") { value("disclosure-kinds-v2") }
            jsonPath("$.targets") { value(201) }
            jsonPath("$.kinds[0].kind") { value("SUPPLY_CONTRACT") }
            jsonPath("$.kinds[0].use") { value("ENTRY") }
            jsonPath("$.kinds[0].confidencePct") { value("97.5") }
            jsonPath("$.kinds[0].checks.ci") { value(false) }
            jsonPath("$.kinds[0].passed") { value(false) }
            jsonPath("$.kinds[0].ci975LowerPct") { value(-0.02) }
            jsonPath("$.kinds[0].overlapping") { value(250) }
            jsonPath("$.kinds[0].entryMissing") { value(3) }
            jsonPath("$.kinds[0].exits.STOP_LOSS") { value(200) }
            jsonPath("$.kinds[0].scored[0].receivedOn") { value("2026-11-03") }
            jsonPath("$.kinds[0].scored[0].entryDate") { value("2026-11-04") }
            jsonPath("$.kinds[0].scoredTruncated") { value(true) }
        }
        verify { disclosureScores.run(null, null) }
        post("/api/trading/backtests/disclosure-scores", """{"from":"2024-12-04","to":"2026-12-03"}""").andExpect { status { isOk() } }
        verify { disclosureScores.run(LocalDate.of(2024, 12, 4), LocalDate.of(2026, 12, 3)) }
        mvc.get("/api/trading/backtests/disclosure-scores/latest").andExpect {
            status { isOk() }
            jsonPath("$.disclosures") { value(1700) }
        }
        every { query.latestDisclosureScore() } returns null
        mvc.get("/api/trading/backtests/disclosure-scores/latest").andExpect {
            status { isOk() }
            content { string("null") }
        }
    }

    @Test
    fun disclosureScoringMapsBusyBadAndSlowRunsLikeTheOtherMeasurements() {
        every { disclosureScores.run(any(), any()) } throws BacktestBusy()
        post("/api/trading/backtests/disclosure-scores", "{}").andExpect { status { isConflict() } }
        every { disclosureScores.run(any(), any()) } throws BacktestRequestInvalid("no KR index members to score disclosures against")
        post("/api/trading/backtests/disclosure-scores", "{}").andExpect { status { isBadRequest() } }
        every { disclosureScores.run(any(), any()) } throws BacktestTimedOut(Duration.ofMinutes(30))
        post("/api/trading/backtests/disclosure-scores", "{}").andExpect { status { isServiceUnavailable() } }
    }
}
