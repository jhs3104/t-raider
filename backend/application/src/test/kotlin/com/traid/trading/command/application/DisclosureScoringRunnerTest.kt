package com.traid.trading.command.application

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.DisclosureSignalKindService
import com.traid.trading.command.domain.vo.DisclosureExit
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import com.traid.trading.command.domain.vo.DisclosureSignalKind.DILUTION
import com.traid.trading.command.domain.vo.DisclosureSignalKind.SHAREHOLDER_RETURN
import com.traid.trading.command.domain.vo.DisclosureSignalKind.SUPPLY_CONTRACT
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.PricePoint
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.MathContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DisclosureScoringRunnerTest {
    // 한국 시각 12:00. 오늘(12-04) 봉은 아직 거래 중이다.
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-04T03:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 4)

    private val a = Symbol("005930")
    private val b = Symbol("000660")
    private val c = Symbol("035420")

    // 채점 대상(비중 순 1개)과 상관없이 국내 구성 종목 셋 모두로 채점한다. 미국 구성 종목은 쓰지 않는다.
    private val membership =
        IndexMembership(
            listOf(
                IndexMemberSet(
                    "KOSPI200",
                    Market.KR,
                    clock.instant().minus(Duration.ofDays(1)),
                    null,
                    listOf(a to 30.0, b to 20.0, c to 10.0).map { (s, w) -> IndexMember("KOSPI200", Market.KR, s, "kr${s.value}", w) },
                ),
                IndexMemberSet(
                    "SP500",
                    Market.US,
                    clock.instant().minus(Duration.ofDays(1)),
                    null,
                    listOf(IndexMember("SP500", Market.US, Symbol("AAPL"), "Apple", 5.0)),
                ),
            ),
        )

    private val live =
        RuleSet(
            version = "fixture",
            primaryModel = "jev",
            scope = TradingScope.INDEX_MEMBERS,
            selection = SelectionOptions(backtestMembers = 1),
        )

    private val noHistory =
        object : StoredJudgmentHistory {
            override fun judgments(
                from: Instant,
                to: Instant,
            ): List<JudgmentInput> = emptyList()

            override fun nasdaqReadings(
                from: Instant,
                to: Instant,
            ): List<IndicatorReading> = emptyList()
        }

    private val noStore =
        object : BacktestResultStore {
            override fun save(record: BacktestRecord) {}

            override fun latest(): BacktestRecord? = null
        }

    private val first = LocalDate.of(2025, 3, 3)

    /** [first]부터 평일 [n]개. */
    private fun weekdays(n: Int): List<LocalDate> =
        generateSequence(first) { it.plusDays(1) }.filter { it.dayOfWeek.value <= 5 }.take(n).toList()

    private val days = weekdays(60) + listOf(today.minusDays(1), today)

    private fun bars(price: (Int) -> Pair<Int, Int>): List<DailyBar> =
        days.mapIndexed { i, d ->
            val (open, close) = price(i)
            DailyBar(d, BigDecimal(open), BigDecimal(close))
        }

    // 접수일 03-07(금)은 4번째 봉이다. 그 봉의 시가는 50이라 접수일 봉으로 사면 수익률이 크게 달라진다.
    private val receipt = days[4]

    private val defaultBars: Map<Symbol, List<DailyBar>> =
        mapOf(
            // 5번째 봉(03-10) 시가 100에 사서, 진입일을 첫날로 20번째 거래일인 24번째 봉 종가 120에 판다.
            a to
                bars { i ->
                    if (i == 4) {
                        50 to 100
                    } else if (i < 5) {
                        100 to 100
                    } else {
                        (100 + i - 5) to (101 + i - 5)
                    }
                },
            b to bars { 200 to 200 },
            c to bars { i -> if (i == 24) 105 to 110 else 100 to 100 },
        )

    private class Bars(
        val by: Map<Symbol, List<DailyBar>>,
    ) : BacktestBarSource {
        val asked = mutableListOf<Pair<Symbol, Pair<LocalDate, LocalDate>>>()

        override fun bars(
            symbol: Symbol,
            market: Market,
            from: LocalDate,
            to: LocalDate,
        ): List<DailyBar> {
            asked += symbol to (from to to)
            return by[symbol].orEmpty()
        }
    }

    private fun backtests(bars: BacktestBarSource) =
        BacktestRunner(
            live,
            TradingLimits(),
            { emptyList() },
            bars,
            noHistory,
            noStore,
            { BigDecimal("1400") },
            clock,
            { membership },
            { _, _, _ -> error("disclosure scoring must not read index bars") },
        )

    /** 실제 저장소처럼 버전과 기간을 묻지만, 이 가짜는 저장된 것을 모두 돌려준다. 버전 거르기는 실행기도 한다. */
    private class Stored(
        val rows: List<ClassifiedDisclosure>,
    ) : ClassifiedDisclosureStore {
        val asked = mutableListOf<Triple<String, LocalDate, LocalDate>>()

        override fun upsert(disclosures: List<ClassifiedDisclosure>) = error("scoring must not write disclosures")

        override fun read(
            kindRuleVersion: String,
            from: LocalDate,
            to: LocalDate,
        ): List<ClassifiedDisclosure> {
            asked += Triple(kindRuleVersion, from, to)
            return rows
        }
    }

    private class Scores : DisclosureScoreStore {
        var last: DisclosureScoreRecord? = null

        override fun save(record: DisclosureScoreRecord) {
            last = record
        }

        override fun latest(): DisclosureScoreRecord? = last
    }

    private var seq = 0

    private fun row(
        kind: DisclosureSignalKind,
        symbol: Symbol?,
        on: LocalDate = receipt,
        version: String = DisclosureSignalKindService.RULE_VERSION,
    ) = ClassifiedDisclosure(
        "2025%010d".format(++seq),
        symbol,
        Exchange.KOSPI,
        "corp",
        "name",
        on,
        kind,
        version,
        clock.instant(),
    )

    private fun run(
        rows: List<ClassifiedDisclosure>,
        bars: Bars = Bars(defaultBars),
        scores: Scores = Scores(),
        from: LocalDate? = first,
        to: LocalDate? = today,
        listLimit: Int = DisclosureScoringRunner.MAX_LISTED_SIGNALS,
    ): DisclosureScoreRecord = DisclosureScoringRunner(backtests(bars), Stored(rows), scores, clock, listLimit).run(from, to)

    private fun DisclosureScoreRecord.kind(k: DisclosureSignalKind) = kinds.single { it.kind == k }

    @Test
    fun theRunnerBuysTheDayAfterReceiptEvenWhenTheReceiptDayBarExists() {
        val record = run(listOf(row(SUPPLY_CONTRACT, a)))
        val s = record.kind(SUPPLY_CONTRACT).signals.single()
        assertEquals(receipt, s.signal.receivedOn)
        assertEquals(days[5], s.outcome.entryDate)
        assertEquals(0, BigDecimal(100).compareTo(s.outcome.entryPrice))
        assertEquals(days[24], s.outcome.exitDate)
        assertEquals(20, s.outcome.heldTradingDays)
        assertEquals(DisclosureExit.MAX_HOLDING, s.outcome.exit)
    }

    @Test
    fun excessIsNetOfCostsMinusTheEqualWeightAverageOfKrMembersOverTheSameHolding() {
        val s = run(listOf(row(SUPPLY_CONTRACT, a))).kind(SUPPLY_CONTRACT).signals.single()
        assertEquals(0, BigDecimal("19.7").compareTo(s.outcome.netReturnPct), "20% gross minus 0.3% round trip")
        // a 20%, b 0%, c 10%(진입일 시가 100 → 청산일 종가 110)
        val members = BigDecimal(30).divide(BigDecimal(3), MathContext.DECIMAL64)
        assertEquals(0, members.compareTo(s.membersReturnPct))
        assertEquals(0, BigDecimal("19.7").subtract(members).compareTo(s.excessOverMembersPct))
        val summary = run(listOf(row(SUPPLY_CONTRACT, a))).kind(SUPPLY_CONTRACT).summary
        assertEquals(1, summary.signals)
        assertEquals(
            0,
            BigDecimal("19.7").subtract(members).setScale(6, java.math.RoundingMode.HALF_UP).compareTo(summary.meanExcessOverMembersPct),
        )
    }

    @Test
    fun onlyRowsOfTheCurrentKindRuleVersionAreRead() {
        val scores = Scores()
        val stored = Stored(listOf(row(SUPPLY_CONTRACT, a), row(SHAREHOLDER_RETURN, b, version = "disclosure-kinds-v1")))
        val record = DisclosureScoringRunner(backtests(Bars(defaultBars)), stored, scores, clock).run(first, today)
        assertEquals(listOf(Triple(DisclosureSignalKindService.RULE_VERSION, first, today)), stored.asked)
        assertEquals(DisclosureSignalKindService.RULE_VERSION, record.kindRuleVersion)
        assertEquals(1, record.disclosures)
        assertEquals(0, record.kind(SHAREHOLDER_RETURN).detected)
        assertEquals(1, record.kind(SUPPLY_CONTRACT).detected)
    }

    @Test
    fun onlyTodaysKrIndexMembersAreScoredAndAllOfThemNotJustTheScoringTargets() {
        val bars = Bars(defaultBars)
        val record =
            run(
                listOf(
                    row(SUPPLY_CONTRACT, c),
                    row(SUPPLY_CONTRACT, Symbol("123456")),
                    row(SUPPLY_CONTRACT, null),
                    row(SUPPLY_CONTRACT, Symbol("AAPL")),
                ),
                bars,
            )
        assertEquals(3, record.targets)
        assertEquals(3, record.targetsWithBars)
        assertEquals(setOf(a, b, c), bars.asked.map { it.first }.toSet())
        assertTrue(bars.asked.all { it.second == first to today }, "no warmup is needed")
        assertEquals(4, record.disclosures)
        assertEquals(3, record.outsideTargets)
        assertEquals(1, record.kind(SUPPLY_CONTRACT).detected)
        assertEquals(
            c,
            record
                .kind(SUPPLY_CONTRACT)
                .signals
                .single()
                .signal.symbol,
        )
    }

    @Test
    fun overlappingUnfinishedAndMissingBarsAreCountedNotScored() {
        val bars = Bars(defaultBars - b)
        val record =
            run(
                listOf(
                    // 5번째 봉에 사서 24번째 봉 종가에 판다.
                    row(SHAREHOLDER_RETURN, a),
                    row(SHAREHOLDER_RETURN, a, on = days[10]),
                    // 앞 거래의 청산일 접수도 겹친 것이다.
                    row(SHAREHOLDER_RETURN, a, on = days[24]),
                    // 46번째 봉에 사면 오늘 전까지 20거래일이 없어 끝나지 않고, 끝나지 않은 거래는 끝까지 막는다.
                    row(SHAREHOLDER_RETURN, a, on = days[45]),
                    row(SHAREHOLDER_RETURN, a, on = days[50]),
                    row(SHAREHOLDER_RETURN, b),
                    row(DILUTION, a, on = days[10]),
                ),
                bars,
            )
        val k = record.kind(SHAREHOLDER_RETURN)
        assertEquals(6, k.detected)
        assertEquals(1, k.scored)
        assertEquals(3, k.overlapping)
        assertEquals(1, k.unfinished)
        assertEquals(1, k.withoutBars)
        assertEquals(0, k.entryMissing)
        assertEquals(0, k.unscored)
        assertEquals(mapOf("MAX_HOLDING" to 1), k.exits)
        assertEquals(2, record.targetsWithBars)
        // 종류마다 따로 센다: 희석 공시는 같은 종목의 자사주 거래와 겹치지 않는다.
        assertEquals(1, record.kind(DILUTION).scored)
    }

    @Test
    fun aBarThatMayStillBeTradingIsNotUsed() {
        // 51번째 봉에 사서 어제(12-03)까지 10거래일이다. 오늘(12-04) 봉의 시가 50을 쓰면 손절로 끝나 채점된다.
        val fallsToday = bars { i -> if (days[i] == today) 50 to 50 else 100 to 100 }
        val record = run(listOf(row(SUPPLY_CONTRACT, c, on = days[50])), Bars(defaultBars + (c to fallsToday)))
        assertEquals(1, record.kind(SUPPLY_CONTRACT).unfinished)
        assertEquals(0, record.kind(SUPPLY_CONTRACT).scored)
    }

    @Test
    fun theNextTradingDayIsTheMarketsAndASymbolWithoutThatBarIsCountedNotScored() {
        // 시장(a, b)은 03-10에 열렸는데 c는 그날 봉이 없다. c의 다음 봉(03-11)으로 사지 않는다.
        val halted = defaultBars.getValue(c).filter { it.date != days[5] }
        val record = run(listOf(row(SUPPLY_CONTRACT, c), row(SUPPLY_CONTRACT, a)), Bars(defaultBars + (c to halted)))
        val k = record.kind(SUPPLY_CONTRACT)
        assertEquals(2, k.detected)
        assertEquals(1, k.entryMissing)
        assertEquals(1, k.scored)
        assertEquals(
            a,
            k.signals
                .single()
                .signal.symbol,
        )
    }

    @Test
    fun everyKindCarriesItsCriteriaAndVerdictAndTheRecordIsStored() {
        val scores = Scores()
        val record = run(listOf(row(SUPPLY_CONTRACT, a)), scores = scores)
        assertEquals(record, scores.last)
        assertEquals(DisclosureSignalKind.entries, record.kinds.map { it.kind })
        for (k in record.kinds) {
            assertEquals(k.kind, k.criteria.kind)
            assertEquals(false, k.passed, "one signal never passes")
        }
        assertEquals("fixture", record.ruleSetVersion)
    }

    @Test
    fun defaultRangeIsThreeYearsEndingToday() {
        val bars = Bars(defaultBars)
        val stored = Stored(emptyList())
        val record = DisclosureScoringRunner(backtests(bars), stored, Scores(), clock).run(null, null)
        assertEquals(today.minusYears(3), record.from)
        assertEquals(today, record.to)
        assertEquals(today.minusYears(3), stored.asked.single().second)
    }

    @Test
    fun rowsOutsideTheRangeAreNotScored() {
        val record = run(listOf(row(SUPPLY_CONTRACT, a, on = first.minusDays(1))), from = first)
        assertEquals(0, record.disclosures)
    }

    @Test
    fun theListIsCappedButStatisticsUseEverySignal() {
        val record = run(listOf(row(SUPPLY_CONTRACT, a), row(SUPPLY_CONTRACT, c)), listLimit = 1)
        val k = record.kind(SUPPLY_CONTRACT)
        assertEquals(2, k.scored)
        assertEquals(2, k.summary.signals)
        assertEquals(1, k.signals.size)
        assertTrue(k.signalsTruncated)
        assertEquals(
            PricePoint.CLOSE,
            k.signals
                .single()
                .outcome.exitPoint,
        )
    }

    @Test
    fun scoringHasNoDisclosureSourceSoItCannotCallDart() {
        val params = DisclosureScoringRunner::class.java.constructors.flatMap { it.parameterTypes.toList() }
        assertTrue(params.none { DisclosureHistorySource::class.java.isAssignableFrom(it) })
    }

    @Test
    fun withoutKrMembersTheRunIsRefused() {
        val watchlistRules = live.copy(scope = TradingScope.WATCHLIST)
        val runner =
            BacktestRunner(
                watchlistRules,
                TradingLimits(),
                { listOf(com.traid.common.Instrument(a, Market.KR, "a")) },
                Bars(defaultBars),
                noHistory,
                noStore,
                { BigDecimal("1400") },
                clock,
                { membership },
            )
        assertFailsWith<BacktestRequestInvalid> { DisclosureScoringRunner(runner, Stored(emptyList()), Scores(), clock).run(first, today) }
    }
}
