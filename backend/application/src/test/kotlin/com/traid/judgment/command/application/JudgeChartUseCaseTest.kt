package com.traid.judgment.command.application

import com.traid.account.query.AccountQuery
import com.traid.account.query.ChartDrawingQuery
import com.traid.account.query.ChartDrawingView
import com.traid.account.query.DrawingPointView
import com.traid.account.query.WatchlistView
import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.entity.ChartJudgment
import com.traid.judgment.command.domain.repository.ChartJudgmentRepository
import com.traid.judgment.command.domain.vo.ChartDirection
import com.traid.market.query.CandlePageView
import com.traid.market.query.CandleView
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JudgeChartUseCaseTest {
    private val kst = ZoneId.of("Asia/Seoul")
    private val sym = Symbol("005930")

    private class MemoryRepo : ChartJudgmentRepository {
        val rows = mutableListOf<ChartJudgment>()

        override fun saveIfAbsent(judgment: ChartJudgment): Boolean {
            if (rows.any {
                    it.symbol == judgment.symbol &&
                        it.asOfBar == judgment.asOfBar &&
                        it.modelId == judgment.modelId &&
                        it.promptVersion == judgment.promptVersion
                }
            ) {
                return false
            }
            rows += judgment
            return true
        }

        override fun find(
            symbol: Symbol,
            asOfBar: LocalDate,
            modelId: String,
            promptVersion: String,
        ) = rows.firstOrNull { it.symbol == symbol && it.asOfBar == asOfBar && it.modelId == modelId && it.promptVersion == promptVersion }
    }

    private class FakeModel(
        override val enabled: Boolean = true,
        var behavior: () -> ChartAnswer = { ChartAnswer(ChartDirection.UP, BigDecimal("0.7"), listOf("지지선 위"), 70000.0) },
    ) : ChartJudgmentModel {
        override val modelId = "ollama:test"
        override val promptVersion = "chart-v1"
        var calls = 0
        var lastInput: String? = null

        override fun judge(snapshotJson: String): ChartAnswer {
            calls++
            lastInput = snapshotJson
            return behavior()
        }
    }

    private val repo = MemoryRepo()
    private val market = mockk<MarketQuery>()
    private val drawings = mockk<ChartDrawingQuery>()
    private val listed = mockk<ListedStockQuery>()
    private val account = mockk<AccountQuery>()

    private fun candles(last: String) =
        (0 until 120).map { i ->
            val date = LocalDate.parse(last).minusDays((119 - i).toLong())
            val base = 70000.0 + i * 50 + (if (i % 7 == 0) 400 else 0)
            CandleView(
                date.atStartOfDay(kst).toInstant(),
                BigDecimal(base),
                BigDecimal(base + 300),
                BigDecimal(base - 300),
                BigDecimal(base + 100),
                BigDecimal(1000 + i),
            )
        }

    private fun service(
        model: FakeModel,
        now: String = "2026-11-10T09:00:00Z",
        lastBar: String = "2026-11-10",
    ): JudgeChartUseCase {
        every { market.instrumentCandlePage(sym, "1d", any(), any()) } returns CandlePageView(candles(lastBar), null)
        every { drawings.drawings(sym, "1d") } returns emptyList()
        every { listed.exchangeOf(sym, Market.KR) } returns Exchange.KOSPI
        return JudgeChartUseCase(
            model,
            market,
            drawings,
            listed,
            account,
            repo,
            {
                it.toString()
            },
            Clock.fixed(
                Instant.parse(now),
                ZoneId.of("UTC"),
            ),
            com.traid.judgment.command.domain.vo
                .ThresholdPolicy(java.math.BigDecimal("0.6")),
        )
    }

    @Test
    fun createsAJudgmentWithSnapshotAndModelIds() {
        val model = FakeModel()
        val r = service(model).judge(sym, Market.KR)
        val j = assertIs<ChartJudgeResult.Created>(r).judgment
        assertEquals(LocalDate.parse("2026-11-10"), j.asOfBar)
        assertEquals("ollama:test", j.modelId)
        assertEquals("chart-v1", j.promptVersion)
        assertEquals(Exchange.KOSPI, j.exchange)
        assertTrue(j.inputSnapshot.contains("recent_close_changes_pct"))
        assertTrue(j.inputSnapshot.contains("support_resistance"))
        assertEquals(j.inputSnapshot, model.lastInput)
        // 판정할 때 적용한 기준값과 판단 보류 여부를 함께 저장한다.
        assertEquals(0, java.math.BigDecimal("0.6").compareTo(j.threshold))
        assertEquals(j.probability < java.math.BigDecimal("0.6"), j.withheld)
        assertEquals(1, repo.rows.size)
    }

    @Test
    fun snapshotIncludesUserDrawingsAsPrices() {
        val model = FakeModel()
        val svc = service(model)
        every { drawings.drawings(sym, "1d") } returns
            listOf(
                ChartDrawingView("1", "HORIZONTAL", "1d", 71234.0, null, null, Instant.parse("2026-11-01T00:00:00Z")),
                ChartDrawingView(
                    "2",
                    "TREND",
                    "1d",
                    null,
                    DrawingPointView(LocalDate.parse("2026-10-01").atStartOfDay(kst).toInstant(), 70000.0),
                    DrawingPointView(LocalDate.parse("2026-10-11").atStartOfDay(kst).toInstant(), 70500.0),
                    Instant.parse("2026-11-01T00:00:00Z"),
                ),
            )
        svc.judge(sym, Market.KR)
        val input = model.lastInput!!
        assertTrue(input.contains("user_drawings"))
        assertTrue(input.contains("horizontal_level"))
        assertTrue(input.contains("71234.0"))
        assertTrue(input.contains("trend_line"))
        // 10일에 500원 오르는 선을 30일 더 늘리면 마지막 봉(11-10) 자리에서 70500 + 50 * 30 = 72000
        assertTrue(input.contains("price_at_last_bar=72000.0"), input)
    }

    @Test
    fun sameBarIsNotJudgedTwice() {
        val model = FakeModel()
        val svc = service(model)
        assertIs<ChartJudgeResult.Created>(svc.judge(sym, Market.KR))
        val again = svc.judge(sym, Market.KR)
        assertIs<ChartJudgeResult.AlreadyJudged>(again)
        assertEquals(1, model.calls)
        assertEquals(1, repo.rows.size)
    }

    @Test
    fun newBarIsJudgedAgainAsANewRow() {
        val model = FakeModel()
        service(model).judge(sym, Market.KR)
        service(model, now = "2026-11-11T09:00:00Z", lastBar = "2026-11-11").judge(sym, Market.KR)
        assertEquals(2, repo.rows.size)
    }

    @Test
    fun invalidOutputIsDiscardedNotStored() {
        val model = FakeModel(behavior = { throw InvalidModelOutputException("probability out of [0,1]") })
        val r = service(model).judge(sym, Market.KR)
        assertIs<ChartJudgeResult.Invalid>(r)
        assertTrue(repo.rows.isEmpty())
    }

    @Test
    fun unreachableModelStoresNothing() {
        val model = FakeModel(behavior = { throw ModelUnreachableException("down") })
        assertIs<ChartJudgeResult.Unreachable>(service(model).judge(sym, Market.KR))
        assertTrue(repo.rows.isEmpty())
    }

    @Test
    fun disabledModelIsNeverCalled() {
        val model = FakeModel(enabled = false)
        assertIs<ChartJudgeResult.Disabled>(service(model).judge(sym, Market.KR))
        assertEquals(0, model.calls)
    }

    @Test
    fun unsettledBarOfTodayIsLeftOut() {
        // 한국 시간 11시: 11-10 일봉은 아직 확정 전이라 기준 봉은 11-09다.
        val model = FakeModel()
        val j = assertIs<ChartJudgeResult.Created>(service(model, now = "2026-11-10T02:00:00Z").judge(sym, Market.KR)).judgment
        assertEquals(LocalDate.parse("2026-11-09"), j.asOfBar)
    }

    @Test
    fun tooFewBarsMeansNoData() {
        val model = FakeModel()
        val svc = service(model)
        every { market.instrumentCandlePage(sym, "1d", any(), any()) } returns CandlePageView(candles("2026-11-10").takeLast(10), null)
        assertIs<ChartJudgeResult.NoData>(svc.judge(sym, Market.KR))
    }

    @Test
    fun judgeWatchedCoversWatchlistOfThatMarketOnly() {
        val model = FakeModel()
        val svc = service(model)
        every { account.watchlist() } returns
            listOf(
                WatchlistView(sym, Market.KR, "삼성전자", Instant.EPOCH),
                WatchlistView(Symbol("NVDA"), Market.US, "엔비디아", Instant.EPOCH),
            )
        every { account.holdings() } returns emptyList()
        val report = svc.judgeWatched(Market.KR)
        assertEquals(1, report.created)
        verify(exactly = 1) { market.instrumentCandlePage(sym, "1d", any(), any()) }
    }
}
