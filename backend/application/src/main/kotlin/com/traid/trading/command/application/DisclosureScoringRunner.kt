package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.DisclosureOutcomeService
import com.traid.trading.command.domain.service.DisclosureSignalKindService
import com.traid.trading.command.domain.service.SignalOutcomeService
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DisclosureOutcome
import com.traid.trading.command.domain.vo.DisclosureScoreCriteria
import com.traid.trading.command.domain.vo.DisclosureScoreSummary
import com.traid.trading.command.domain.vo.DisclosureSignal
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import com.traid.trading.command.domain.vo.ScoredDisclosure
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * [detected] = 채점된 것([scored]) + 같은 종류·종목의 앞 채점용 거래와 겹쳐 뺀 것([overlapping]) + 끝나지 않은 것([unfinished])
 * + 그 종목의 일봉이 없는 것([withoutBars]) + 시장의 다음 거래일에 그 종목 봉이 없어 사지 않은 것([entryMissing])
 * + 청산했지만 구성 종목 평균 수익률을 낼 수 없는 것([unscored]).
 * [criteria]는 미리 적은 기준이고 [passed]는 그 기준으로 낸 결과다. [signals]는 최근 것부터 일부만 남긴다.
 */
data class DisclosureKindScore(
    val kind: DisclosureSignalKind,
    val criteria: DisclosureScoreCriteria,
    val summary: DisclosureScoreSummary,
    val detected: Int,
    val overlapping: Int,
    val unfinished: Int,
    val withoutBars: Int,
    val entryMissing: Int,
    val unscored: Int,
    val scored: Int,
    val exits: Map<String, Int>,
    val signals: List<ScoredDisclosure>,
    val signalsTruncated: Boolean,
) {
    val passed: Boolean get() = criteria.passed(summary)
}

/**
 * [targets]는 오늘 기준 국내 구성 종목 수, [targetsWithBars]는 그중 일봉을 받은 수다.
 * [disclosures]는 기간 안의 지금 버전 공시 수이고, [outsideTargets]는 그중 구성 종목이 아니거나 종목 코드가 없어 채점하지 않은 수다.
 */
data class DisclosureScoreRecord(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val kindRuleVersion: String,
    val from: LocalDate,
    val to: LocalDate,
    val targets: Int,
    val targetsWithBars: Int,
    val disclosures: Int,
    val outsideTargets: Int,
    val kinds: List<DisclosureKindScore>,
)

interface DisclosureScoreStore {
    fun save(record: DisclosureScoreRecord)

    fun latest(): DisclosureScoreRecord?
}

/**
 * 공시 신호 채점(ADR-0034 2단계). 1단계가 저장한 공시를 다시 받지 않고 읽고, 국내 구성 종목의 일봉을 한 번 받아
 * 종류·종목마다 [DisclosureOutcomeService.followInTurn]으로 채점한다. 비용을 빼고 같은 기간 국내 구성 종목 균등 평균을 뺀다.
 * 신뢰구간과 앞뒤 절반은 진입일로 묶는다(ADR-0034 변경 2026-12-06. 차트 신호 채점은 신호 봉 날짜로 묶는다).
 * 시장의 거래일은 받은 국내 구성 종목 일봉 날짜의 합집합이다. 한도와 보유 수는 보지 않는다.
 * 구성 종목은 오늘 기준이다(생존 편향). 체결은 낙관적이다.
 */
class DisclosureScoringRunner(
    private val backtests: BacktestRunner,
    private val disclosures: ClassifiedDisclosureStore,
    private val store: DisclosureScoreStore,
    private val clock: Clock,
    private val listLimit: Int = MAX_LISTED_SIGNALS,
) {
    fun run(
        from: LocalDate? = null,
        to: LocalDate? = null,
    ): DisclosureScoreRecord {
        val (start, end) = MeasurementRange.resolve(from, to, clock, DisclosureCountRunner.DEFAULT_YEARS)
        val prepared = backtests.prepare(start, end, priceOnly = true, maxDays = MeasurementRange.MAX_DAYS)
        val members =
            prepared.members
                .members(Market.KR)
                .map { Instrument(it.symbol, it.market, it.name) }
                .sortedBy { it.symbol.value }
        if (members.isEmpty()) throw BacktestRequestInvalid("no KR index members to score disclosures against")
        val memberSymbols = members.map { it.symbol }.toSet()

        // 이름 목록을 바꾸면 버전이 오른다. 옛 버전으로 나눈 줄을 섞으면 수익률을 본 뒤 목록을 고친 것과 같아진다(ADR-0034).
        val version = DisclosureSignalKindService.RULE_VERSION
        val rows =
            disclosures
                .read(version, start, end)
                // 저장소가 이미 거르지만, 저장소 구현이 바뀌어도 버전과 기간이 섞이지 않게 여기서 한 번 더 거른다.
                .filter { it.kindRuleVersion == version && !it.receivedOn.isBefore(start) && !it.receivedOn.isAfter(end) }
        val signals =
            rows.mapNotNull { r ->
                r.symbol?.takeIf { it in memberSymbols }?.let { DisclosureSignal(r.rceptNo, r.kind, it, r.receivedOn) }
            }

        val series = MeasurementRange.completedOnly(backtests.fetchBars(members, start, end), clock)
        val candles: Map<Symbol, List<DailyCandle>> =
            series.associate { s -> s.symbol to s.bars.map { DailyCandle(it.date, it.open, it.high, it.low, it.close, it.volume) } }
        val benchmark = candles.values.map { bars -> bars.associateBy { it.date } }
        val marketDays =
            candles.values
                .flatMap { bars -> bars.map { it.date } }
                .distinct()
                .sorted()
        val cost = prepared.rules.costs.roundTripPct(Market.KR)

        val kinds =
            DisclosureSignalKind.entries.map { kind ->
                MeasurementRange.checkInterrupted()
                val ofKind = signals.filter { it.kind == kind }
                var withoutBars = 0
                val followed = mutableListOf<Pair<DisclosureSignal, DisclosureOutcome>>()
                for ((symbol, list) in ofKind.groupBy { it.symbol }) {
                    val bars = candles[symbol]
                    if (bars == null) {
                        withoutBars += list.size
                    } else {
                        followed += DisclosureOutcomeService.followInTurn(list, bars, marketDays, cost)
                    }
                }
                score(kind, followed, withoutBars, benchmark, start, end)
            }
        val record =
            DisclosureScoreRecord(
                ranAt = clock.instant(),
                ruleSetVersion = prepared.rules.version,
                kindRuleVersion = version,
                from = start,
                to = end,
                targets = members.size,
                targetsWithBars = candles.size,
                disclosures = rows.size,
                outsideTargets = rows.size - signals.size,
                kinds = kinds,
            )
        store.save(record)
        return record
    }

    private fun score(
        kind: DisclosureSignalKind,
        followed: List<Pair<DisclosureSignal, DisclosureOutcome>>,
        withoutBars: Int,
        benchmark: List<Map<LocalDate, DailyCandle>>,
        start: LocalDate,
        end: LocalDate,
    ): DisclosureKindScore {
        val closed = followed.mapNotNull { (signal, outcome) -> (outcome as? DisclosureOutcome.Closed)?.let { signal to it } }
        val scored =
            closed.mapNotNull { (signal, outcome) ->
                SignalOutcomeService
                    .equalWeightReturnPct(benchmark, outcome.entryDate, outcome.exitDate, outcome.exitPoint)
                    ?.let { ScoredDisclosure(signal, outcome, it) }
            }
        val recent =
            scored.sortedWith(
                compareByDescending<ScoredDisclosure> { it.signal.receivedOn }
                    .thenBy { it.signal.symbol.value }
                    .thenBy { it.signal.rceptNo },
            )
        val summary = DisclosureScoreSummary.of(scored.map { it.outcome.entryDate to it.excessOverMembersPct }, start, end)
        return DisclosureKindScore(
            kind = kind,
            criteria = DisclosureScoreCriteria.of(kind),
            summary = summary,
            detected = followed.size + withoutBars,
            overlapping = followed.count { it.second == DisclosureOutcome.Overlapping },
            unfinished = followed.count { it.second == DisclosureOutcome.Unfinished },
            withoutBars = withoutBars,
            entryMissing = followed.count { it.second == DisclosureOutcome.EntryMissing },
            unscored = closed.size - scored.size,
            scored = scored.size,
            exits = scored.groupingBy { it.outcome.exit.name }.eachCount().toSortedMap(),
            signals = recent.take(listLimit),
            signalsTruncated = recent.size > listLimit,
        )
    }

    companion object {
        /** 결과(응답, result_json)에 남기는 공시 목록의 종류별 상한. 통계는 채점된 것 모두로 낸다. */
        const val MAX_LISTED_SIGNALS = 500
    }
}
