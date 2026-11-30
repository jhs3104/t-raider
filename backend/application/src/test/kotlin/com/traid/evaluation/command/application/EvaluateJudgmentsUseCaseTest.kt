package com.traid.evaluation.command.application

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.evaluation.command.domain.entity.Outcome
import com.traid.evaluation.command.domain.repository.OutcomeRepository
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.CandleView
import com.traid.market.query.DailyBarView
import com.traid.market.query.GlobalIndicatorView
import com.traid.market.query.IndexQuoteView
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.ListedStockView
import com.traid.market.query.MarketQuery
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EvaluateJudgmentsUseCaseTest {
    private var now = Instant.parse("2026-11-13T09:00:00Z")
    private val published = Instant.parse("2026-11-06T01:00:00Z") // KST 금 10:00 -> R=11-06, CLOSE

    private fun view(
        verdict: VerdictView = VerdictView.POSITIVE,
        symbol: Symbol? = Symbol("005930"),
        withheld: Boolean = false,
        late: Boolean = false,
        backfill: Boolean = false,
        judgedAt: Instant = published.plusSeconds(60),
        market: Market = Market.KR,
        publishedAt: Instant = published,
        modelId: String = "jev",
    ) = JudgmentView(
        id = UUID.randomUUID(),
        articleId = UUID.randomUUID(),
        targetSymbol = symbol,
        targetMarket = market,
        modelId = modelId,
        verdict = verdict,
        probability = BigDecimal("0.8"),
        withheld = withheld,
        reason = null,
        publishedAt = publishedAt,
        judgedAt = judgedAt,
        late = late,
        backfill = backfill,
        promptVersion = "v1",
    )

    private fun bar(
        date: String,
        open: String,
        close: String,
    ) = DailyBarView(LocalDate.parse(date), BigDecimal(open), BigDecimal(open), BigDecimal(open), BigDecimal(close), BigDecimal.ONE)

    private class FakeJudgments(
        var list: List<JudgmentView>,
    ) : JudgmentQuery {
        var range: Pair<Instant, Instant>? = null

        override fun forArticles(ids: Collection<UUID>) = emptyMap<UUID, List<JudgmentView>>()

        override fun primaryModelId() = "jev"

        override fun byIds(ids: Collection<UUID>) = list.filter { it.id in ids }

        override fun all(
            from: Instant,
            to: Instant,
        ): List<JudgmentView> {
            range = from to to
            return list.filter { it.judgedAt >= from && it.judgedAt < to }
        }
    }

    private class FakeMarket(
        var stock: List<DailyBarView>,
        var bench: List<DailyBarView>,
        var failSymbols: Set<Symbol> = emptySet(),
    ) : MarketQuery {
        var stockCalls = 0
        var benchCalls = 0
        val benchExchanges = mutableListOf<Exchange?>()
        var kosdaqBench: List<DailyBarView>? = null

        override fun indexBoard() = emptyList<IndexQuoteView>()

        override fun globalIndicators() = emptyList<GlobalIndicatorView>()

        override fun dailyBars(
            symbol: Symbol,
            market: Market,
            from: LocalDate,
            to: LocalDate,
        ): List<DailyBarView> {
            stockCalls++
            check(symbol !in failSymbols) { "market data down" }
            return stock.filter { it.date in from..to }
        }

        override fun benchmarkDailyBars(
            market: Market,
            from: LocalDate,
            to: LocalDate,
            exchange: Exchange?,
        ): List<DailyBarView> {
            benchCalls++
            benchExchanges += exchange
            return (if (exchange == Exchange.KOSDAQ && kosdaqBench != null) kosdaqBench!! else bench).filter { it.date in from..to }
        }

        override fun instrumentCandlePage(
            symbol: Symbol,
            interval: String,
            count: Int,
            before: java.time.Instant?,
        ) = com.traid.market.query
            .CandlePageView(emptyList<CandleView>(), null)
    }

    private class FakeListed(
        private val stocks: List<ListedStockView> = emptyList(),
    ) : ListedStockQuery {
        override fun all() = stocks

        override fun search(
            text: String,
            limit: Int,
        ) = emptyList<ListedStockView>()
    }

    private class FakeOutcomes : OutcomeRepository {
        val map = mutableMapOf<UUID, Outcome>()

        override fun save(outcome: Outcome) {
            map[outcome.judgmentId] = outcome
        }

        override fun findByJudgmentIds(ids: Collection<UUID>) = ids.mapNotNull { map[it] }
    }

    // 11-06 금 R, 11-09 월(+1), 11-10, 11-11, 11-12, 11-13(+5)
    private val stockBars =
        listOf(
            bar("2026-11-05", "99", "100"),
            bar("2026-11-06", "100", "100"),
            bar("2026-11-09", "101", "103"),
            bar("2026-11-10", "103", "104"),
            bar("2026-11-11", "104", "105"),
            bar("2026-11-12", "105", "106"),
            bar("2026-11-13", "106", "110"),
        )
    private val benchBars =
        listOf(
            bar("2026-11-05", "1000", "1000"),
            bar("2026-11-06", "1000", "1000"),
            bar("2026-11-09", "1000", "1010"),
            bar("2026-11-10", "1010", "1010"),
            bar("2026-11-11", "1010", "1010"),
            bar("2026-11-12", "1010", "1010"),
            bar("2026-11-13", "1010", "1020"),
        )

    private fun service(
        judgments: FakeJudgments,
        market: FakeMarket,
        outcomes: FakeOutcomes,
        listed: ListedStockQuery = FakeListed(),
    ) = EvaluateJudgmentsUseCase(judgments, market, listed, outcomes, Duration.ofDays(30), Clock.fixed(now, ZoneOffset.UTC))

    @Test
    fun serviceSkipsBackfillButEvaluatesWithheld() {
        val withheld = view(withheld = true)
        val backfill = view(backfill = true)
        val outcomes = FakeOutcomes()
        service(FakeJudgments(listOf(withheld, backfill)), FakeMarket(stockBars, benchBars), outcomes).evaluatePending()
        assertEquals(setOf(withheld.id), outcomes.map.keys)
        assertTrue(outcomes.map.getValue(withheld.id).withheld)
    }

    @Test
    fun actionableIsTrueOnlyWhenJudgedBeforeReferencePriceTime() {
        val fast = view() // 발행 10:00, 판정 10:01, 기준은 15:30 종가
        val slow = view(judgedAt = Instant.parse("2026-11-06T06:30:00Z")) // 종가 시각 이후에 끝난 판정
        val outcomes = FakeOutcomes()
        service(FakeJudgments(listOf(fast, slow)), FakeMarket(stockBars, benchBars), outcomes).evaluatePending()
        assertEquals(true, outcomes.map.getValue(fast.id).actionable)
        assertEquals(false, outcomes.map.getValue(slow.id).actionable)
    }

    @Test
    fun serviceReevaluatesUntilFiveDayHorizonFilled() {
        val j = view()
        val outcomes = FakeOutcomes()
        val market = FakeMarket(stockBars.dropLast(1), benchBars.dropLast(1))
        val svc = service(FakeJudgments(listOf(j)), market, outcomes)
        svc.evaluatePending()
        val first = outcomes.map.getValue(j.id)
        assertNull(first.hit5d)
        assertNull(first.return5d)
        assertEquals(LocalDate.parse("2026-11-06"), first.referenceDay)
        assertEquals(0, BigDecimal("0.03").compareTo(first.return1d))
        assertEquals(0, BigDecimal("0.02").compareTo(first.excess1d)) // 3% - 1%
        assertEquals(true, first.hit1d)

        market.stock = stockBars
        market.bench = benchBars
        svc.evaluatePending()
        val second = outcomes.map.getValue(j.id)
        assertEquals(0, BigDecimal("0.10").compareTo(second.return5d))
        assertEquals(0, BigDecimal("0.08").compareTo(second.excess5d))
        assertEquals(true, second.hit5d)

        // 5일치가 채워졌으면 더 이상 다시 계산하지 않는다.
        market.stock = emptyList()
        svc.evaluatePending()
        assertEquals(second, outcomes.map.getValue(j.id))
    }

    @Test
    fun marketWideUsesBenchmarkReturnAsExcess() {
        val j = view(symbol = null, verdict = VerdictView.NEGATIVE)
        val outcomes = FakeOutcomes()
        service(FakeJudgments(listOf(j)), FakeMarket(emptyList(), benchBars), outcomes).evaluatePending()
        val o = outcomes.map.getValue(j.id)
        assertEquals(0, BigDecimal("0.01").compareTo(o.return1d))
        assertEquals(0, BigDecimal("0.01").compareTo(o.excess1d))
        assertEquals(false, o.hit1d) // 악재인데 올랐다
    }

    @Test
    fun lateFlagIsStoredAndOneFailureDoesNotStopOthers() {
        val bad = view(symbol = Symbol("BAD"))
        val late = view(late = true)
        val outcomes = FakeOutcomes()
        val market = FakeMarket(stockBars, benchBars, failSymbols = setOf(Symbol("BAD")))
        service(FakeJudgments(listOf(bad, late)), market, outcomes).evaluatePending()
        assertNull(outcomes.map[bad.id])
        assertTrue(assertNotNull(outcomes.map[late.id]).late)
    }

    @Test
    fun onlyJudgmentsWithinLookbackAreEvaluated() {
        val judgments = FakeJudgments(emptyList())
        service(judgments, FakeMarket(stockBars, benchBars), FakeOutcomes()).evaluatePending()
        assertEquals(now.minusSeconds(30L * 86400), judgments.range?.first)
    }

    @Test
    fun noOutcomeBeforeReferenceBarExists() {
        now = Instant.parse("2026-11-06T02:00:00Z")
        val j = view(judgedAt = Instant.parse("2026-11-06T01:30:00Z"))
        val outcomes = FakeOutcomes()
        // 오늘(11-06) 장중이라 종가가 확정 전이므로 기준 가격을 잡지 않는다.
        service(FakeJudgments(listOf(j)), FakeMarket(stockBars.take(2), benchBars.take(2)), outcomes).evaluatePending()
        assertTrue(outcomes.map.isEmpty())
    }

    @Test
    fun usMarketWideOpenReferenceIsPreviousCloseNotFredOpen() {
        // FRED 일봉은 시가=종가. 한국 시각 금 10:00 발행 = 뉴욕 목 20:00(11-05 마감 뒤) -> R=11-06, OPEN
        val fred =
            listOf("2026-11-05" to "100", "2026-11-06" to "98", "2026-11-09" to "97", "2026-11-10" to "99")
                .map { (d, c) -> bar(d, c, c) }
        val j = view(symbol = null, market = Market.US, verdict = VerdictView.NEGATIVE)
        val outcomes = FakeOutcomes()
        service(FakeJudgments(listOf(j)), FakeMarket(emptyList(), fred), outcomes).evaluatePending()
        val o = outcomes.map.getValue(j.id)
        assertEquals(LocalDate.parse("2026-11-06"), o.referenceDay)
        assertEquals(0, BigDecimal("100").compareTo(o.referencePrice))
        assertEquals(0, BigDecimal("-0.03").compareTo(o.return1d)) // 97 / 100 - 1, 반응일 R의 하락도 센다
        assertEquals(true, o.hit1d)
    }

    @Test
    fun krMarketWideBeforeOpenUsesPreviousKospiClose() {
        val kospi = listOf(bar("2026-11-05", "985", "990"), bar("2026-11-06", "995", "1000"), bar("2026-11-09", "1000", "1010"))
        val j = view(symbol = null, publishedAt = Instant.parse("2026-11-05T23:00:00Z")) // KST 11-06 08:00
        val outcomes = FakeOutcomes()
        service(FakeJudgments(listOf(j)), FakeMarket(emptyList(), kospi), outcomes).evaluatePending()
        val o = outcomes.map.getValue(j.id)
        assertEquals(LocalDate.parse("2026-11-06"), o.referenceDay)
        assertEquals(0, BigDecimal("990").compareTo(o.referencePrice))
        assertEquals(0, BigDecimal("0.0202020202").compareTo(o.return1d?.setScale(10, java.math.RoundingMode.HALF_UP)))
    }

    @Test
    fun fetchesEachSeriesOncePerRun() {
        val js = listOf("jev", "kev", "laya").map { view(modelId = it) }
        val market = FakeMarket(stockBars, benchBars)
        service(FakeJudgments(js), market, FakeOutcomes()).evaluatePending()
        assertEquals(1, market.stockCalls)
        assertEquals(1, market.benchCalls)
    }

    @Test
    fun kosdaqStockIsComparedAgainstKosdaqIndex() {
        val j = view(symbol = Symbol("247540"))
        val listed = FakeListed(listOf(ListedStockView(Symbol("247540"), "에코프로비엠", Market.KR, Exchange.KOSDAQ)))
        // 코스피는 +2%, 코스닥은 +5%. 종목은 +10%.
        val kosdaq =
            listOf(
                bar("2026-11-05", "500", "500"),
                bar("2026-11-06", "500", "500"),
                bar("2026-11-09", "500", "510"),
                bar("2026-11-10", "510", "510"),
                bar("2026-11-11", "510", "510"),
                bar("2026-11-12", "510", "510"),
                bar("2026-11-13", "510", "525"),
            )
        val market = FakeMarket(stockBars, benchBars).also { it.kosdaqBench = kosdaq }
        val outcomes = FakeOutcomes()
        service(FakeJudgments(listOf(j)), market, outcomes, listed).evaluatePending()
        assertEquals(listOf<Exchange?>(Exchange.KOSDAQ), market.benchExchanges)
        assertEquals(
            0,
            BigDecimal("0.05").compareTo(
                outcomes.map
                    .getValue(j.id)
                    .return5d!!
                    .subtract(outcomes.map.getValue(j.id).excess5d!!),
            ),
        )
    }

    @Test
    fun kospiStockAndUnknownExchangeUseDefaultBenchmark() {
        val j = view()
        val listed = FakeListed(listOf(ListedStockView(Symbol("005930"), "삼성전자", Market.KR, Exchange.KOSPI)))
        val market = FakeMarket(stockBars, benchBars)
        service(FakeJudgments(listOf(j)), market, FakeOutcomes(), listed).evaluatePending()
        assertEquals(listOf<Exchange?>(null), market.benchExchanges)
    }
}
