package com.traid.trading.command.application

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.DisclosureSignalKindService
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/** 건수를 내는 종목 묶음. 앞의 둘은 오늘 기준 구성 종목이다(생존 편향). */
enum class DisclosureCountGroup {
    /** 오늘 쓸 수 있는 코스피200 구성 종목 전체. */
    INDEX_MEMBERS_KR,

    /** 신호 채점(ADR-0033)이 쓰는 대상 종목 가운데 국내 것. 비중 순이라 구성 종목의 일부일 수 있다. */
    SCORING_TARGETS_KR,

    /** 코스피 상장사 공시 전체. */
    KOSPI,

    /** 코스닥 상장사 공시 전체. */
    KOSDAQ,
}

/** [symbols]는 종목 목록으로 정한 묶음의 종목 수다. 거래소로 정한 묶음은 null이다. [byYear]는 접수일의 해마다다. */
data class DisclosureGroupCount(
    val group: DisclosureCountGroup,
    val symbols: Int?,
    val counts: Map<DisclosureSignalKind, Int>,
    val byYear: Map<DisclosureSignalKind, Map<Int, Int>>,
)

/** 말머리를 뗀 이름 하나. [count]는 말머리 없이 나온 수, [tagged]는 말머리가 붙어 신호가 되지 않은 수, [kind]는 말머리 없는 이름의 분류다. */
data class DisclosureNameCount(
    val name: String,
    val count: Int,
    val tagged: Int,
    val kind: DisclosureSignalKind?,
)

data class DisclosureCountRecord(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate,
    val to: LocalDate,
    val calls: Int,
    val windowsPlanned: Int,
    val windowsFetched: Int,
    val rows: Int,
    val stored: Int,
    val failures: List<DisclosureFetchFailure>,
    val groups: List<DisclosureGroupCount>,
    val names: List<DisclosureNameCount>,
    val namesTruncated: Boolean,
    /** 이 실행이 이름 표에 쓴 키워드. */
    val nameKeywords: List<String>,
)

interface DisclosureCountStore {
    fun save(record: DisclosureCountRecord)

    fun latest(): DisclosureCountRecord?
}

/**
 * 공시 종류별 건수 세기(ADR-0034 1단계). 시장 전체 과거 공시를 받아 종류로 나누고, 나뉜 것만 저장하고, 묶음·종류·해마다 센다.
 * 가격과 수익률은 보지 않는다. 일봉을 부르지 않는다. 이름 목록을 수익률을 보기 전에 고정하려는 단계다.
 * 이름별 건수 표는 분류되지 않은 이름도 키워드([NAME_KEYWORDS])가 들어 있으면 넣어서 표기 차이를 사람이 보게 한다.
 * 받다가 실패하면 그때까지 받은 것으로 세고 실패한 기간을 남긴다.
 */
class DisclosureCountRunner(
    private val backtests: BacktestRunner,
    private val source: DisclosureHistorySource,
    private val disclosures: ClassifiedDisclosureStore,
    private val store: DisclosureCountStore,
    private val clock: Clock,
    private val nameLimit: Int = MAX_LISTED_NAMES,
) {
    fun run(
        from: LocalDate? = null,
        to: LocalDate? = null,
    ): DisclosureCountRecord {
        if (!source.enabled) throw DisclosureHistoryUnavailable()
        val (start, end) = MeasurementRange.resolve(from, to, clock, DEFAULT_YEARS)
        val prepared = backtests.prepare(start, end, priceOnly = true, maxDays = MeasurementRange.MAX_DAYS)
        val members =
            prepared.members
                .members(Market.KR)
                .map { it.symbol }
                .toSet()
        val targets =
            prepared.targets
                .filter { it.market == Market.KR }
                .map { it.symbol }
                .toSet()
        val fetchedAt = clock.instant()

        val tally = Tally(members, targets)
        val stats =
            source.fetch(start, end) { page ->
                MeasurementRange.checkInterrupted()
                val classified = page.mapNotNull { tally.add(it) }.map { (row, kind) -> row.classified(kind, fetchedAt) }
                if (classified.isNotEmpty()) disclosures.upsert(classified)
            }

        val names =
            tally.names.entries
                .map { (name, c) -> DisclosureNameCount(name, c.count, c.tagged, DisclosureSignalKindService.classify(name)) }
                .sortedWith(compareByDescending<DisclosureNameCount> { it.count + it.tagged }.thenBy { it.name })
        val record =
            DisclosureCountRecord(
                ranAt = clock.instant(),
                ruleSetVersion = prepared.rules.version,
                from = start,
                to = end,
                calls = stats.calls,
                windowsPlanned = stats.windowsPlanned,
                windowsFetched = stats.windowsFetched,
                rows = tally.rows,
                stored = tally.stored,
                failures = stats.failures,
                groups =
                    DisclosureCountGroup.entries.map { g ->
                        DisclosureGroupCount(
                            group = g,
                            symbols =
                                when (g) {
                                    DisclosureCountGroup.INDEX_MEMBERS_KR -> members.size
                                    DisclosureCountGroup.SCORING_TARGETS_KR -> targets.size
                                    else -> null
                                },
                            counts =
                                DisclosureSignalKind.entries.associateWith { k ->
                                    tally.byGroup[g]
                                        ?.get(k)
                                        ?.values
                                        ?.sum() ?: 0
                                },
                            byYear =
                                DisclosureSignalKind.entries.associateWith { k ->
                                    tally.byGroup[g]
                                        ?.get(k)
                                        ?.toSortedMap()
                                        .orEmpty()
                                },
                        )
                    },
                names = names.take(nameLimit),
                namesTruncated = names.size > nameLimit,
                nameKeywords = NAME_KEYWORDS,
            )
        store.save(record)
        return record
    }

    private class NameCount {
        var count = 0
        var tagged = 0
    }

    private class Tally(
        private val members: Set<Symbol>,
        private val targets: Set<Symbol>,
    ) {
        var rows = 0
        var stored = 0
        val byGroup = HashMap<DisclosureCountGroup, MutableMap<DisclosureSignalKind, MutableMap<Int, Int>>>()
        val names = HashMap<String, NameCount>()

        // 세는 줄(분류되거나 키워드가 든 것)만 접수 번호를 기억한다. 오늘이 든 기간은 받는 사이에 쪽이 밀려 같은 줄이 다시 올 수 있다.
        private val seen = HashSet<String>()

        /** 분류된 줄이면 그 종류를 돌려준다. */
        fun add(row: DisclosureListing): Pair<DisclosureListing, DisclosureSignalKind>? {
            rows++
            val normalized = DisclosureSignalKindService.normalize(row.reportName)
            val kind = DisclosureSignalKindService.classify(row.reportName)
            val named = NAME_KEYWORDS.any { normalized.contains(it) }
            if (kind == null && !named) return null
            if (!seen.add(row.rceptNo)) return null
            if (named) {
                val c = names.getOrPut(DisclosureSignalKindService.withoutLeadingTags(row.reportName)) { NameCount() }
                if (DisclosureSignalKindService.hasLeadingTag(row.reportName)) c.tagged++ else c.count++
            }
            if (kind == null) return null
            stored++
            for (g in groupsOf(row)) {
                byGroup
                    .getOrPut(g) { HashMap() }
                    .getOrPut(kind) { HashMap() }
                    .merge(row.receivedOn.year, 1, Int::plus)
            }
            return row to kind
        }

        private fun groupsOf(row: DisclosureListing): List<DisclosureCountGroup> =
            buildList {
                val symbol = row.symbol
                if (symbol != null && symbol in members) add(DisclosureCountGroup.INDEX_MEMBERS_KR)
                if (symbol != null && symbol in targets) add(DisclosureCountGroup.SCORING_TARGETS_KR)
                when (row.exchange) {
                    Exchange.KOSPI -> add(DisclosureCountGroup.KOSPI)
                    Exchange.KOSDAQ -> add(DisclosureCountGroup.KOSDAQ)
                    else -> Unit
                }
            }
    }

    private fun DisclosureListing.classified(
        kind: DisclosureSignalKind,
        at: Instant,
    ) = ClassifiedDisclosure(
        rceptNo,
        symbol,
        exchange,
        corpName,
        reportName,
        receivedOn,
        kind,
        DisclosureSignalKindService.RULE_VERSION,
        at,
    )

    companion object {
        /** ADR-0034 2절: 토스 일봉이 닿는 최대(약 3년, [MeasurementRange.MAX_DAYS])를 채점 기간으로 쓰므로 건수도 같은 기간으로 센다. */
        const val DEFAULT_YEARS = 3L

        /** 이름별 건수 표에 넣는 이름의 조건. 분류 목록과 따로이고, 표기 차이를 찾으려고 넓게 잡는다. */
        val NAME_KEYWORDS: List<String> = listOf("자기주식", "소각", "공급계약", "유상증자", "사채")

        /** 결과(응답, result_json)에 남기는 이름 수의 상한. 많이 나온 이름부터 남긴다. */
        const val MAX_LISTED_NAMES = 500
    }
}
