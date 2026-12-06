package com.traid.trading.command.application

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.DisclosureSignalKindService
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import com.traid.trading.command.domain.vo.DisclosureSignalKind.DILUTION
import com.traid.trading.command.domain.vo.DisclosureSignalKind.SHAREHOLDER_RETURN
import com.traid.trading.command.domain.vo.DisclosureSignalKind.SUPPLY_CONTRACT
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DisclosureCountRunnerTest {
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-04T03:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 4)

    // 비중 순: 005930 > 000660 > 035420. 채점 대상은 비중 순 2개다.
    private val membership =
        IndexMembership(
            listOf(
                IndexMemberSet(
                    "KOSPI200",
                    Market.KR,
                    clock.instant().minus(Duration.ofDays(1)),
                    null,
                    listOf("005930" to 30.0, "000660" to 20.0, "035420" to 10.0).map { (s, w) ->
                        IndexMember("KOSPI200", Market.KR, Symbol(s), "kr$s", w)
                    },
                ),
            ),
        )

    private val live =
        RuleSet(
            version = "fixture",
            primaryModel = "jev",
            scope = TradingScope.INDEX_MEMBERS,
            selection = SelectionOptions(backtestMembers = 2),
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

    /** 건수 세기는 가격을 보지 않는다. 일봉이나 지수 일봉을 부르면 실패한다. */
    private fun backtests() =
        BacktestRunner(
            live,
            TradingLimits(),
            { emptyList() },
            { _, _, _, _ -> error("counting must not read price bars") },
            noHistory,
            noStore,
            { BigDecimal("1400") },
            clock,
            { membership },
            { _, _, _ -> error("counting must not read index bars") },
        )

    private class FakeSource(
        val pages: List<List<DisclosureListing>>,
        val failures: List<DisclosureFetchFailure> = emptyList(),
        override val enabled: Boolean = true,
    ) : DisclosureHistorySource {
        val asked = mutableListOf<Pair<LocalDate, LocalDate>>()

        override fun fetch(
            from: LocalDate,
            to: LocalDate,
            onPage: (List<DisclosureListing>) -> Unit,
        ): DisclosureFetchStats {
            asked += from to to
            pages.forEach(onPage)
            return DisclosureFetchStats(calls = pages.size, windowsPlanned = 13, windowsFetched = 13, failures = failures)
        }
    }

    private class MemoryDisclosures : ClassifiedDisclosureStore {
        val saved = linkedMapOf<String, ClassifiedDisclosure>()
        var batches = 0

        override fun upsert(disclosures: List<ClassifiedDisclosure>) {
            batches++
            disclosures.forEach { saved[it.rceptNo] = it }
        }

        override fun read(
            kindRuleVersion: String,
            from: LocalDate,
            to: LocalDate,
        ): List<ClassifiedDisclosure> = error("counting does not read stored disclosures")
    }

    private class MemoryCounts : DisclosureCountStore {
        var last: DisclosureCountRecord? = null

        override fun save(record: DisclosureCountRecord) {
            last = record
        }

        override fun latest(): DisclosureCountRecord? = last
    }

    private var seq = 0

    private fun row(
        name: String,
        code: String?,
        cls: String,
        on: LocalDate = LocalDate.of(2025, 6, 2),
        no: String = "2025%010d".format(++seq),
    ) = DisclosureListing(
        no,
        when (cls) {
            "Y" -> Exchange.KOSPI
            "K" -> Exchange.KOSDAQ
            else -> null
        },
        "corp$code",
        code?.let(::Symbol),
        name,
        on,
    )

    private val pages =
        listOf(
            listOf(
                // 지수 구성 종목이자 채점 대상(005930), 코스피
                row("주요사항보고서(자기주식취득결정)", "005930", "Y", LocalDate.of(2024, 3, 4)),
                row("주식소각결정", "005930", "Y", LocalDate.of(2025, 3, 4)),
                // 지수 구성 종목이지만 채점 대상 밖(035420)
                row("단일판매ㆍ공급계약체결", "035420", "Y"),
                // 정정 공시는 세지 않지만 이름 표에는 나온다
                row("[기재정정]단일판매ㆍ공급계약체결", "035420", "Y"),
                // 코스닥
                row("단일판매ㆍ공급계약체결(자회사의주요경영사항)", "123456", "K"),
                row("주요사항보고서(유상증자결정)", "222222", "K"),
            ),
            listOf(
                // 종속회사 희석과 결과 보고는 신호가 아니다
                row("유상증자결정(종속회사의주요경영사항)", "222222", "K"),
                row("자기주식취득결과보고서", "005930", "Y"),
                // 비상장(E)은 지수·시장 묶음에 들지 않지만 저장은 한다
                row("주요사항보고서(전환사채권발행결정)", null, "E"),
                // 키워드가 없는 이름은 표에 없다
                row("영업(잠정)실적(공정공시)", "005930", "Y"),
                row("단일판매·공급계약체결", "000660", "Y"),
            ),
        )

    private fun runner(
        source: DisclosureHistorySource = FakeSource(pages),
        disclosures: MemoryDisclosures = MemoryDisclosures(),
        counts: MemoryCounts = MemoryCounts(),
        nameLimit: Int = DisclosureCountRunner.MAX_LISTED_NAMES,
    ) = DisclosureCountRunner(backtests(), source, disclosures, counts, clock, nameLimit)

    private fun DisclosureCountRecord.group(g: DisclosureCountGroup) = groups.single { it.group == g }

    private fun counts(
        sr: Int,
        sc: Int,
        d: Int,
    ): Map<DisclosureSignalKind, Int> = mapOf(SHAREHOLDER_RETURN to sr, SUPPLY_CONTRACT to sc, DILUTION to d)

    @Test
    fun countsEachKindForEveryGroup() {
        val record = runner().run(null, null)
        assertEquals(counts(2, 1, 0), record.group(DisclosureCountGroup.INDEX_MEMBERS_KR).counts)
        assertEquals(3, record.group(DisclosureCountGroup.INDEX_MEMBERS_KR).symbols)
        assertEquals(counts(2, 0, 0), record.group(DisclosureCountGroup.SCORING_TARGETS_KR).counts)
        assertEquals(2, record.group(DisclosureCountGroup.SCORING_TARGETS_KR).symbols)
        assertEquals(counts(2, 1, 0), record.group(DisclosureCountGroup.KOSPI).counts)
        assertNull(record.group(DisclosureCountGroup.KOSPI).symbols)
        assertEquals(counts(0, 1, 1), record.group(DisclosureCountGroup.KOSDAQ).counts)
        assertEquals(
            listOf(
                DisclosureCountGroup.INDEX_MEMBERS_KR,
                DisclosureCountGroup.SCORING_TARGETS_KR,
                DisclosureCountGroup.KOSPI,
                DisclosureCountGroup.KOSDAQ,
            ),
            record.groups.map { it.group },
        )
    }

    @Test
    fun countsPerKindPerYearByReceiptDate() {
        val record = runner().run(null, null)
        assertEquals(
            mapOf(SHAREHOLDER_RETURN to mapOf(2024 to 1, 2025 to 1), SUPPLY_CONTRACT to mapOf(2025 to 1), DILUTION to emptyMap()),
            record.group(DisclosureCountGroup.KOSPI).byYear,
        )
    }

    @Test
    fun defaultRangeIsThreeYearsEndingTodayAndRunStatsAreKept() {
        val source = FakeSource(pages)
        val record = runner(source = source).run(null, null)
        assertEquals(listOf(today.minusYears(3) to today), source.asked)
        assertEquals(today.minusYears(3), record.from)
        assertEquals(today, record.to)
        assertEquals(2, record.calls)
        assertEquals(13, record.windowsFetched)
        assertEquals(11, record.rows)
        assertEquals("fixture", record.ruleSetVersion)
        assertEquals(DisclosureCountRunner.NAME_KEYWORDS, record.nameKeywords)
        assertTrue(record.failures.isEmpty())
    }

    @Test
    fun storesOnlyClassifiedEventsOncePerPage() {
        val disclosures = MemoryDisclosures()
        val record = runner(disclosures = disclosures).run(null, null)
        assertEquals(
            listOf(
                "주요사항보고서(자기주식취득결정)",
                "주식소각결정",
                "단일판매ㆍ공급계약체결",
                "단일판매ㆍ공급계약체결(자회사의주요경영사항)",
                "주요사항보고서(유상증자결정)",
                "주요사항보고서(전환사채권발행결정)",
            ),
            disclosures.saved.values.map { it.reportName },
        )
        assertEquals(2, disclosures.batches)
        assertEquals(6, record.stored)
        val unlisted = disclosures.saved.values.last()
        assertNull(unlisted.symbol)
        assertNull(unlisted.exchange)
        assertEquals(DILUTION, unlisted.kind)
        assertEquals(DisclosureSignalKindService.RULE_VERSION, unlisted.kindRuleVersion)
        assertEquals(clock.instant(), unlisted.fetchedAt)
        assertEquals(
            Exchange.KOSPI,
            disclosures.saved.values
                .first()
                .exchange,
        )
        assertEquals(
            Symbol("005930"),
            disclosures.saved.values
                .first()
                .symbol,
        )
    }

    @Test
    fun nameTableShowsEveryKeywordNameWithItsKindAndTaggedCount() {
        val names = runner().run(null, null).names.associateBy { it.name }
        assertEquals(
            setOf(
                "주요사항보고서(자기주식취득결정)",
                "주식소각결정",
                "단일판매ㆍ공급계약체결",
                "단일판매ㆍ공급계약체결(자회사의주요경영사항)",
                "주요사항보고서(유상증자결정)",
                "유상증자결정(종속회사의주요경영사항)",
                "자기주식취득결과보고서",
                "주요사항보고서(전환사채권발행결정)",
                "단일판매·공급계약체결",
            ),
            names.keys,
        )
        val supply = names.getValue("단일판매ㆍ공급계약체결")
        assertEquals(1, supply.count)
        assertEquals(1, supply.tagged)
        assertEquals(SUPPLY_CONTRACT, supply.kind)
        assertNull(names.getValue("자기주식취득결과보고서").kind)
        assertNull(names.getValue("유상증자결정(종속회사의주요경영사항)").kind)
        assertNull(names.getValue("단일판매·공급계약체결").kind)
    }

    @Test
    fun theSameReceiptNumberIsCountedOnce() {
        val dup = row("주식소각결정", "005930", "Y", no = "20250000000099")
        val record = runner(source = FakeSource(listOf(listOf(dup), listOf(dup)))).run(null, null)
        assertEquals(counts(1, 0, 0), record.group(DisclosureCountGroup.KOSPI).counts)
        assertEquals(1, record.names.single().count)
        assertEquals(1, record.stored)
    }

    @Test
    fun nameTableIsCappedMostFrequentFirst() {
        val many = (1..5).map { row("주식소각결정", "005930", "Y") } + row("자기주식취득결과보고서", "005930", "Y")
        val record = runner(source = FakeSource(listOf(many)), nameLimit = 1).run(null, null)
        assertEquals(listOf("주식소각결정"), record.names.map { it.name })
        assertTrue(record.namesTruncated)
    }

    @Test
    fun aFailedWindowIsKeptAndWhatWasFetchedIsStillCounted() {
        val failure = DisclosureFetchFailure(LocalDate.of(2025, 3, 4), LocalDate.of(2025, 6, 3), 7, "status=020")
        val counts = MemoryCounts()
        val record = runner(source = FakeSource(pages.take(1), listOf(failure)), counts = counts).run(null, null)
        assertEquals(listOf(failure), record.failures)
        assertEquals(counts(2, 1, 0), record.group(DisclosureCountGroup.KOSPI).counts)
        assertEquals(record, counts.last)
    }

    @Test
    fun disabledSourceIsRefusedBeforeAnythingRuns() {
        val source = FakeSource(pages, enabled = false)
        assertFailsWith<DisclosureHistoryUnavailable> { runner(source = source).run(null, null) }
        assertTrue(source.asked.isEmpty())
    }

    @Test
    fun rangeIsCheckedLikeTheOtherMeasurements() {
        assertFailsWith<BacktestRequestInvalid> { runner().run(today.minusYears(4), today) }
        assertFailsWith<BacktestRequestInvalid> { runner().run(today, today.minusDays(1)) }
    }
}
